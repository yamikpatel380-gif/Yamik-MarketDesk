package com.marketdesk.pos;

import android.graphics.Bitmap;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import org.json.JSONObject;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static com.marketdesk.pos.Json.*;
import static com.marketdesk.pos.MainActivity.*;

final class Register {
    private final MainActivity a;
    private static final String[] METHODS = {"Cash", "UPI", "Card", "Reward"};
    private final Output output;

    Register(MainActivity activity) {
        a = activity;
        output = new Output(activity);
    }

    private JSONObject cart() { return child(a.draft, "cart"); }

    private record CartItem(JSONObject product, Bitmap photo) {}
    private record CartData(List<CartItem> items, Store.Quote quote, String error) {}

    void billing() {
        LinearLayout body = a.page("Billing", "POINT OF SALE", null, true);
        a.full(body, "Search products", false, () -> a.catalog.pickProduct(this::add, this::billing));
        a.space(body, 10);
        JSONObject draft = read(a.draft.toString()), cart = child(draft, "cart"), settings = a.settings;
        a.run(() -> {
            List<CartItem> items = new ArrayList<>();
            for (var keys = cart.keys(); keys.hasNext();) {
                JSONObject p = a.db.product(keys.next());
                Bitmap photo = p.length() == 0 ? null : Photo.thumbnail(s(read(s(p, "data")), "photo"));
                items.add(new CartItem(p, photo));
            }
            try { return new CartData(items, a.db.quote(draft, settings), ""); }
            catch (IllegalArgumentException error) { return new CartData(items, null, error.getMessage()); }
        }, data -> {
            LinearLayout scanner = a.row();
            scanner.setPadding(a.dp(18), a.dp(5), a.dp(18), 0);
            a.expand(scanner, a.button("Scan Barcode", false, this::scan));
            a.footer.addView(scanner);
            a.section(body, "Cart", "Bill options", this::options);
            if (data.items().isEmpty()) a.empty(body, "bag", "Your cart is empty", "Scan a product or search inventory to start a sale.");
            for (CartItem item : data.items()) itemCard(body, item);
            if (!data.error().isEmpty()) {
                LinearLayout warning = a.card(body);
                warning.addView(a.text(data.error(), 14, RED, true));
            }
            if (data.quote() != null && !data.items().isEmpty()) {
                LinearLayout summary = a.card(body);
                a.pair(summary, "Subtotal", a.money(data.quote().subtotal()), false);
                a.pair(summary, "Discounts", a.money(-data.quote().discount()), false);
                if (data.quote().loyalty() > 0) a.pair(summary, "Loyalty discount included", a.money(data.quote().loyalty()), false);
                a.pair(summary, "Tax", a.money(data.quote().tax()), false);
                checkoutFooter(data.quote());
            }
        });
    }

    private void itemCard(LinearLayout body, CartItem item) {
        JSONObject product = item.product();
        String id = s(product, "id");
        JSONObject line = child(cart(), id);
        LinearLayout tile = a.card(body);
        LinearLayout row = a.row();
        row.addView(a.picture(item.photo(), s(product, "name"), true), new LinearLayout.LayoutParams(a.dp(52), a.dp(52)));
        a.gap(row, 10);
        LinearLayout info = a.column();
        info.addView(a.text(s(product, "name"), 15, TEXT, true));
        info.addView(a.text(a.money(n(product, "price")) + "  ·  " + n(product, "stock") + " " + a.t("in stock"), 12, MUTED, false));
        a.expand(row, info);
        tile.addView(row);
        a.space(tile, 8);
        LinearLayout controls = a.row();
        controls.addView(a.button("−", false, () -> quantity(id, n(line, "quantity") - 1, n(product, "stock"))));
        TextView qty = a.text("" + n(line, "quantity"), 16, TEXT, true);
        qty.setGravity(android.view.Gravity.CENTER);
        controls.addView(qty, new LinearLayout.LayoutParams(a.dp(32), -2));
        controls.addView(a.button("+", false, () -> quantity(id, n(line, "quantity") + 1, n(product, "stock"))));
        a.gap(controls, 6);
        a.expand(controls, a.button("Edit line", false, () -> lineEditor(product, line)));
        tile.addView(controls);
    }

    private void lineEditor(JSONObject product, JSONObject line) {
        LinearLayout fields = a.column();
        EditText qty = a.field(fields, "Quantity", "" + n(line, "quantity"), INTEGER);
        EditText discount = a.field(fields, "Item discount (%)", Money.decimal(n(line, "discount")), DECIMAL);
        fields.addView(a.text(a.t("Set quantity to zero to remove this product."), 13, MUTED, false));
        a.form("Edit cart item", fields, "Apply", dialog -> {
            long amount = Long.parseLong(MainActivity.value(qty)), rate = Money.parse(MainActivity.value(discount));
            if (amount < 0 || amount > n(product, "stock") || rate > 10_000) { a.inform("Check available stock and discount."); return; }
            dialog.dismiss();
            put(line, "discount", rate);
            quantity(s(product, "id"), amount, n(product, "stock"));
        });
    }

    private void quantity(String id, long quantity, long stock) {
        if (quantity > stock) { a.inform("Not enough stock."); return; }
        if (quantity <= 0) cart().remove(id);
        else put(child(cart(), id), "quantity", quantity);
        billing();
    }

    void newSale() {
        if (cart().length() == 0) { a.draft = MainActivity.freshDraft(); a.go(1); }
        else a.confirm("Start a new sale", "Hold the current sale and open a new cart?", "Hold and start", () -> hold(() -> a.go(1)));
    }

    void openScanner() {
        a.go(1);
        scan();
    }

    private void scan() {
        a.launchCamera(true, result -> {
            String code = result.getStringExtra("code");
            if (code != null && code.startsWith(Membership.PREFIX)) {
                String token = code.substring(Membership.PREFIX.length());
                a.run(() -> a.db.one("SELECT id FROM customers WHERE membership=?", token), member -> {
                    if (member.length() == 0) { a.inform("Customer Card is not registered on this device."); return; }
                    checkoutWalletCustomer(s(member, "id"));
                });
                return;
            }
            a.run(() -> {
                JSONObject owner = a.db.barcodeOwner(code);
                return owner.length() > 0 && n(owner, "archived") == 0 ? a.db.product(s(owner, "id")) : owner;
            }, product -> {
                if (n(product, "archived") != 0) a.inform("This barcode belongs to an archived product.");
                else if (product.length() > 0) add(product);
                else a.choose("Unknown barcode", new String[]{"Add Product", "Link to Saved Product"}, choice -> {
                    if (choice == 0) a.catalog.editProduct(obj(), code, this::billing, this::add);
                    else a.catalog.chooseProductForBarcode(code, linked -> {
                        billing();
                        add(linked);
                    }, this::billing);
                });
            });
        });
    }

    private void add(JSONObject product) {
        String id = s(product, "id");
        long next = n(child(cart(), id), "quantity") + 1;
        if (next > n(product, "stock")) { a.inform("Not enough stock."); return; }
        if (cart().length() >= 250 && !cart().has(id)) { a.inform("This bill has reached its 250-product limit."); return; }
        long discount = n(child(cart(), id), "discount");
        put(cart(), id, obj("quantity", next, "discount", discount));
        billing();
    }

    private void options() {
        BottomSheetDialog sheet = new BottomSheetDialog(a);
        LinearLayout actions = a.column();
        actions.setPadding(a.dp(20), a.dp(18), a.dp(20), a.dp(24));
        actions.addView(a.text(a.t("Bill options"), 22, TEXT, true));
        a.space(actions, 10);
        a.full(actions, "Hold bill", true, () -> { sheet.dismiss(); hold(this::billing); });
        a.full(actions, "Resume bill", false, () -> { sheet.dismiss(); held(); });
        a.full(actions, "Clear cart", false, () -> {
            sheet.dismiss();
            a.confirm("Clear cart", "Remove every product from the current cart?", "Clear cart", () -> {
                put(a.draft, "cart", obj()); billing();
            });
        });
        a.full(actions, "Cancel bill", false, () -> {
            sheet.dismiss();
            a.confirm("Cancel bill", "Discard this bill and its current cart?", "Cancel bill", () -> {
                String id = s(a.draft, "id");
                a.run(() -> { a.db.removeDraft(id); return true; }, done -> { a.draft = MainActivity.freshDraft(); billing(); });
            });
        });
        sheet.setContentView(actions);
        a.shown(sheet);
    }

    private void hold(Runnable success) {
        if (cart().length() == 0) { a.inform("Add a product before holding a bill."); return; }
        JSONObject current = read(a.draft.toString());
        a.run(() -> { a.db.hold(current); return true; }, ok -> {
            a.draft = MainActivity.freshDraft();
            success.run();
        });
    }

    private void held() {
        LinearLayout body = a.page("Held bills", "BILLING", this::billing, false);
        a.run(() -> a.db.query("SELECT * FROM drafts ORDER BY time DESC"), held -> {
            if (held.isEmpty()) a.empty(body, "bag", "No held bills", "Use Hold bill to save a cart for later.");
            for (JSONObject row : held) {
                JSONObject draft = read(s(row, "data"));
                String label = Dates.format(n(row, "time"), "dd MMM yyyy, HH:mm");
                a.entry(body, "bag", label, child(draft, "cart").length() + " " + a.t("products"), () -> {
                    Runnable resume = () -> { a.draft = draft; billing(); };
                    if (cart().length() == 0 || s(a.draft, "id").equals(s(draft, "id"))) resume.run();
                    else a.confirm("Resume bill", "Hold this cart before resuming the selected bill?", "Hold and resume", () -> hold(resume));
                });
            }
        });
    }

    private void checkoutFooter(Store.Quote quote) {
        LinearLayout total = a.row();
        total.setPadding(a.dp(18), a.dp(9), a.dp(18), a.dp(8));
        LinearLayout label = a.column();
        label.addView(a.caption(a.t("PAYABLE")));
        a.space(label, 3);
        label.addView(a.text(a.money(quote.total()), 23, GREEN, true));
        a.expand(total, label);
        total.addView(a.button("Complete Bill", true, this::customerForBill));
        a.footer.addView(total);
    }

    private void customerForBill() {
        LinearLayout body = a.page("Customer details", "BILLING", this::billing, false);
        java.util.function.Consumer<String> next = this::checkout;
        String previous = s(a.draft, "customer");
        if (!previous.isEmpty()) a.full(body, "Use current customer", false, () -> next.accept(previous));
        a.full(body, "Select existing customer", true, () -> a.catalog.selectCustomer(next, this::customerForBill));
        a.full(body, "Add Customer", false, () -> a.catalog.editCustomer(obj(), this::customerForBill, next));
        a.full(body, "Create Customer Card", false, () -> new Membership(a).choose(this::customerForBill, next));
        a.full(body, "Scan Customer Card", false, () -> new Membership(a).scan(this::customerForBill, next));
        a.full(body, Store.WALK_IN, false, () -> next.accept(""));
    }

    private record PaymentData(Store.Quote quote, JSONObject reward, JSONObject customer, JSONObject wallet) {}

    void checkoutWalletCustomer(String customer) {
        put(a.draft, "customer", customer);
        if (cart().length() == 0) {
            a.go(1);
            a.inform("Customer selected. Add products to begin the bill.");
        } else checkout(customer);
    }

    private PaymentData paymentData(JSONObject draft, String customer) {
        JSONObject member = a.db.customer(customer);
        JSONObject wallet = s(member, "membership").isEmpty() ? obj() : a.db.wallets.ensure(customer);
        return new PaymentData(a.db.quote(draft, a.settings), a.db.customerCard(customer), member, wallet);
    }

    private void checkout(String customer) {
        put(a.draft, "customer", customer);
        JSONObject draft = read(a.draft.toString());
        LinearLayout body = a.page("Checkout", "TAKE PAYMENT", this::customerForBill, false);
        a.run(() -> paymentData(draft, customer), data -> {
            LinearLayout details = a.card(body);
            a.pair(details, "Customer", data.customer().optString("name", Store.WALK_IN), true);
            if (!customer.isEmpty()) {
                a.pair(details, "Mobile", s(data.customer(), "phone"), false);
                if (data.wallet().length() > 0) {
                    a.pair(details, "Customer Card", WalletStore.masked(s(data.wallet(), "number")), false);
                    a.pair(details, "Card status", WalletStore.status(data.customer(), data.wallet()), false);
                    a.pair(details, "Available wallet balance", Money.format(n(data.wallet(), "balance"), "INR"), true);
                }
            }
            if (!s(data.customer(), "membership").isEmpty() && a.currency().equals("INR")) {
                a.full(body, WalletStore.METHOD, true, () -> walletReview(data, false));
                a.full(body, "Split Payment", false, () -> walletReview(data, true));
            }
            paymentForm(body, data.quote(), data.reward());
        }, error -> { a.inform(error); billing(); });
    }

    private void walletReview(PaymentData data, boolean split) {
        String customer = s(data.customer(), "id");
        String draft = s(a.draft, "id");
        WalletUi walletUi = new WalletUi(a);
        long balance = n(data.wallet(), "balance"), total = data.quote().total();
        if (total <= 0) { a.inform("Use regular checkout for a zero-value bill."); return; }
        if (!WalletStore.usable(data.customer(), data.wallet()) || s(data.wallet(), "pin").isEmpty()) {
            a.confirm("Wallet unavailable", "Open the Customer Card to set a PIN, renew it or unfreeze it.",
                    "Open Customer Card", () -> new Membership(a).open(customer, () -> checkout(customer), this::checkout));
            return;
        }
        if (!split && balance < total) {
            a.choose("Insufficient wallet balance", new String[]{"Recharge Wallet", "Pay Remaining Amount with Cash",
                    "Pay Remaining Amount with UPI", "Choose Another Payment Method"}, choice -> {
                if (choice == 0) walletUi.recharge(customer, () -> checkout(customer));
                else if (choice < 3 && balance > 0) walletPayment(data.quote(), draft, customer, balance,
                        choice == 1 ? "Cash" : "UPI", walletUi);
                else checkout(customer);
            });
            return;
        }
        LinearLayout form = a.column();
        a.pair(form, "Bill amount", Money.format(total, "INR"), true);
        a.pair(form, "Available balance", Money.format(balance, "INR"), false);
        if (!split) {
            a.pair(form, "Remaining wallet balance", Money.format(balance - total, "INR"), true);
            a.form("Review wallet payment", form, "Continue to customer PIN", dialog -> {
                dialog.dismiss();
                walletPayment(data.quote(), draft, customer, total, WalletStore.METHOD, walletUi);
            });
            return;
        }
        EditText amount = a.field(form, "Wallet amount", Money.decimal(Math.min(balance, Math.max(0, total - 1))), DECIMAL);
        a.form("Split Payment", form, "Review remainder", dialog -> {
            try {
                long value = Money.parse(MainActivity.value(amount));
                if (value <= 0 || value >= total || value > balance) {
                    a.inform("Enter a wallet amount below the bill total and within the available balance.");
                    return;
                }
                dialog.dismiss();
                a.choose("Remaining payable " + Money.format(total - value, "INR"), new String[]{"Cash", "UPI"}, choice ->
                        walletPayment(data.quote(), draft, customer, value, choice == 0 ? "Cash" : "UPI", walletUi));
            } catch (RuntimeException error) { a.inform("Check the wallet amount."); }
        });
    }

    private void walletPayment(Store.Quote quote, String draft, String customer, long amount, String method, WalletUi ui) {
        long remainder = quote.total() - amount;
        if (method.equals("UPI") && s(a.settings, "upi").isEmpty()) {
            a.inform("Set the store's merchant UPI ID before collecting a split UPI payment.");
            return;
        }
        a.run(() -> a.db.wallets.account(customer), wallet -> {
            long balance = n(wallet, "balance");
            if (balance < amount) { a.inform("Insufficient wallet balance."); checkout(customer); return; }
            LinearLayout summary = a.column();
            a.pair(summary, "Bill amount", Money.format(quote.total(), "INR"), true);
            a.pair(summary, "Pay from wallet", Money.format(amount, "INR"), false);
            a.pair(summary, "Remaining wallet balance", Money.format(balance - amount, "INR"), true);
            if (remainder > 0) a.pair(summary, "Remaining payable by " + method, Money.format(remainder, "INR"), false);
            a.form("Confirm wallet amounts", summary, "Authorize payment", dialog -> {
                dialog.dismiss();
                ui.pin(customer, "Enter customer PIN to authorize " + Money.format(amount, "INR"), permit -> {
                    java.util.function.Consumer<WalletUi.External> pay = external -> {
                        if (!s(a.draft, "id").equals(draft) || !s(a.draft, "customer").equals(customer)) {
                            a.inform("The bill changed. Review payment again."); return;
                        }
                        complete(quote, method, method.equals("Cash") ? remainder : 0, "", "", 0, external.reference(), null,
                                new WalletStore.Plan(amount, permit, external.cashier(), external.reference()));
                    };
                    if (remainder > 0) ui.external(remainder, method, pay);
                    else ui.collectCashier("Confirm MarketDesk Wallet payment",
                            cashier -> pay.accept(new WalletUi.External(method, "", cashier)));
                });
            });
        });
    }

    private void paymentForm(LinearLayout body, Store.Quote quote, JSONObject card) {
        LinearLayout total = a.card(body, 0xff152417, BORDER);
        a.pair(total, "Bill amount", a.money(quote.total()), true);
        int[] selected = {0};
        String[] rewardCode = {""};
        EditText credit = null;
        if (card.length() > 0 && s(card, "currency").equals(a.currency()) && n(card, "frozen") == 0 && n(card, "balance") > 0) {
            LinearLayout reward = a.card(body);
            a.pair(reward, "Available reward credit", a.money(n(card, "balance")), true);
            a.pair(reward, "Reward card", s(card, "number"), false);
            credit = a.field(reward, "Reward amount", "", DECIMAL);
            EditText code = a.field(reward, "Store redemption code", "", PASSWORD);
            MainActivity.change(code, value -> rewardCode[0] = value.trim());
        }
        EditText rewardAmount = credit;
        LinearLayout methodCard = a.card(body);
        a.section(methodCard, "Payment method", null, null);
        com.google.android.material.button.MaterialButton method = a.button("Cash", false, () -> {});
        methodCard.addView(method);
        LinearLayout paymentFields = a.column();
        body.addView(paymentFields);
        java.util.function.LongSupplier reward = () -> rewardAmount == null ? 0 : Money.parse(MainActivity.value(rewardAmount));
        java.util.function.LongSupplier due = () -> Math.max(0, quote.total() - reward.getAsLong());
        EditText cash = a.field(paymentFields, "Cash received", "", DECIMAL);
        TextView change = a.text("", 15, MUTED, true);
        Runnable calculate = () -> {
            try {
                long cashReceived = Money.parse(MainActivity.value(cash));
                SalesMath.Cash amounts = SalesMath.cash(due.getAsLong(), cashReceived);
                change.setText(a.t("Remaining payable") + "  " + a.money(amounts.remaining())
                        + "\n" + a.t("Change to return") + "  " + a.money(amounts.change()));
            } catch (RuntimeException e) { change.setText(a.t("Check the amount entered.")); }
        };
        MainActivity.change(cash, v -> calculate.run());
        if (rewardAmount != null) MainActivity.change(rewardAmount, v -> calculate.run());
        android.widget.HorizontalScrollView scroller = new android.widget.HorizontalScrollView(a);
        LinearLayout notes = a.row();
        for (int amount : new int[]{50, 100, 200, 500, 1000}) {
            notes.addView(a.button(a.money(amount * 100L), false, () -> cash.setText("" + amount)));
            a.gap(notes, 5);
        }
        scroller.addView(notes);
        paymentFields.addView(scroller);
        a.space(paymentFields, 9);
        paymentFields.addView(change);
        calculate.run();
        TextView instructions = a.text("", 14, MUTED, false);
        body.addView(instructions);
        a.space(body, 12);
        com.google.android.material.button.MaterialButton complete = a.button("Complete Sale", true, () -> {});
        body.addView(complete, new LinearLayout.LayoutParams(-1, -2));
        Runnable layout = () -> {
            int idx = selected[0];
            paymentFields.setVisibility(idx == 0 ? android.view.View.VISIBLE : android.view.View.GONE);
            instructions.setText(a.t(switch (idx) {
                case 1 -> "Verify that the funds arrived in your merchant account before confirming.";
                case 2 -> "Take payment on the external terminal and confirm its approved result.";
                case 3 -> "Enter enough store reward credit to cover the full bill.";
                default -> "";
            }));
            complete.setText(a.t(idx == 1 ? "Show UPI QR" : "Complete Sale"));
        };
        String[] regularLabels = {"Cash", "UPI", "Debit/Credit Card (External)", "Store Reward"};
        method.setOnClickListener(v -> a.choose("Payment method", regularLabels, index -> {
            selected[0] = index;
            method.setText(a.t(regularLabels[index]));
            layout.run();
        }));
        complete.setOnClickListener(v -> {
            try {
                long use = reward.getAsLong(), remaining = due.getAsLong();
                if (use > quote.total() || use > n(card, "balance") || (use > 0 && !rewardCode[0].matches("[0-9]{6}")))
                    throw new IllegalArgumentException("Check the reward amount and six-digit redemption code.");
                int idx = selected[0];
                String methodName = METHODS[idx];
                String number = s(card, "number"), code = rewardCode[0];
                long cashReceived = idx == 0 ? Money.parse(MainActivity.value(cash)) : 0;
                if (idx == 0 && cashReceived < remaining) throw new IllegalArgumentException("Cash received is insufficient.");
                if (idx == 3 && (remaining != 0 || use == 0)) throw new IllegalArgumentException("Reward must cover the full bill.");
                if (idx == 1) {
                    if (!a.currency().equals("INR")) throw new IllegalArgumentException("UPI is available for INR bills.");
                    String reference = "MD" + s(a.draft, "id").replace("-", "").substring(0, 22);
                    String uri = Codes.upi(s(a.settings, "upi"), s(a.settings, "name"), remaining, reference);
                    validateRewards(use, number, code, () -> upi(quote, number, code, use, remaining, uri, reference));
                } else if (idx == 2) validateRewards(use, number, code, () -> a.confirm("Record card payment",
                        "Confirm the external card terminal approved the payment.", "Confirm payment received",
                        () -> complete(quote, methodName, cashReceived, number, code, use, "", complete)));
                else complete(quote, methodName, cashReceived, number, code, use, "", complete);
            } catch (RuntimeException error) {
                a.inform(error instanceof ArithmeticException || error instanceof NumberFormatException ? "Check the amount entered." : error.getMessage());
            }
        });
        layout.run();
    }

    private void validateRewards(long reward, String number, String code, Runnable proceed) {
        if (reward == 0) { proceed.run(); return; }
        String customer = s(a.draft, "customer");
        a.run(() -> { a.db.validateReward(customer, number, code, reward); return true; }, valid -> proceed.run());
    }

    private void upi(Store.Quote quote, String number, String code, long use, long remaining, String uri, String reference) {
        a.run(() -> Codes.qr(uri, 650), qr -> {
            LinearLayout form = a.column();
            LinearLayout cardView = a.card(form);
            a.pair(cardView, "Payable", a.money(remaining), true);
            a.pair(cardView, "Merchant", s(a.settings, "name"), false);
            cardView.addView(a.picture(qr, "UPI payment QR", false), new LinearLayout.LayoutParams(-1, a.dp(255)));
            a.space(cardView, 10);
            cardView.addView(a.text(a.t("Awaiting manual confirmation"), 16, WARN, true));
            a.space(cardView, 7);
            cardView.addView(a.text(a.t("Verify that the funds arrived in your merchant account before confirming."), 14, MUTED, false));
            cardView.addView(a.mono(reference, 12, MUTED));
            a.form("UPI payment", form, "Confirm payment received", dialog -> {
                dialog.dismiss();
                complete(quote, "UPI", 0, number, code, use, reference, null);
            });
        });
    }

    private boolean processing;

    private void complete(Store.Quote quote, String method, long received, String number, String code,
                          long reward, String reference, android.view.View button) {
        complete(quote, method, received, number, code, reward, reference, button, null);
    }

    private void complete(Store.Quote quote, String method, long received, String number, String code,
                          long reward, String reference, android.view.View button, WalletStore.Plan wallet) {
        if (processing) return;
        processing = true;
        if (button != null) button.setEnabled(false);
        JSONObject draft = read(a.draft.toString());
        a.run(() -> {
            try { return a.db.complete(draft, quote, method, received, number, code, reward, reference, wallet); }
            finally { a.handler.post(() -> processing = false); }
        }, completed -> {
            a.draft = MainActivity.freshDraft();
            if (wallet != null) a.inform("Wallet payment successful.");
            receipt(completed.id(), () -> a.go(1));
            if (!completed.issuedCode().isEmpty()) a.confirm("Store reward card issued",
                    "Share this one-time display of the store redemption code with the customer: " + completed.issuedCode(),
                    "Done", () -> {});
        }, error -> {
            if (button != null) button.setEnabled(true);
            a.inform(error);
        });
    }

    private record ReceiptData(JSONObject sale, JSONObject details, File image, Bitmap preview) {}

    void receipt(String id, Runnable back) {
        LinearLayout body = a.page("Receipt", "BILL HISTORY", back, false);
        body.addView(a.text(a.t("Preparing receipt…"), 14, MUTED, false));
        a.run(() -> {
            JSONObject sale = a.db.one("SELECT * FROM sales WHERE id=?", id);
            if (sale.length() == 0) throw new IllegalArgumentException("Bill unavailable.");
            List<JSONObject> items = a.db.query("SELECT * FROM items WHERE sale=? ORDER BY rowid", id);
            List<JSONObject> payments = a.db.query("SELECT * FROM payments WHERE sale=? ORDER BY rowid", id);
            JSONObject refund = a.db.one("SELECT * FROM refunds WHERE sale=?", id);
            String stored = s(a.db.one("SELECT data FROM receipts WHERE sale=?", id), "data");
            JSONObject details = stored.isEmpty() ? obj() : read(stored);
            File file = Artwork.receipt(a, sale, items, payments, details, refund);
            return new ReceiptData(sale, details, file, Artwork.preview(file));
        }, result -> {
            body.removeAllViews();
            JSONObject sale = result.sale();
            LinearLayout header = a.card(body, 0xff152417, BORDER);
            a.pair(header, n(sale, "refunded") == 0 ? "Payment received" : "Refunded", Money.format(n(sale, "total"), s(sale, "currency")), true);
            header.addView(a.mono(s(sale, "number"), 11, MUTED));
            JSONObject wallet = child(result.details(), "wallet");
            if (wallet.length() > 0) {
                a.pair(header, "Payment method", WalletStore.METHOD, true);
                a.pair(header, "Customer Card", s(result.details(), "membership"), false);
                a.pair(header, "Previous wallet balance", Money.format(n(wallet, "before_balance"), "INR"), false);
                a.pair(header, "Wallet amount deducted", Money.format(n(wallet, "amount"), "INR"), false);
                a.pair(header, "Remaining wallet balance", Money.format(n(wallet, "after_balance"), "INR"), false);
                a.pair(header, "Loyalty points earned", Long.toString(n(result.details(), "pointsEarned")), false);
                a.pair(header, "Transaction reference", s(wallet, "id"), false);
            }
            a.buttons(body, "Download Image", () -> output.download(result.image()), "Share Image", () -> output.share(result.image(), "", false));
            a.buttons(body, "Send via WhatsApp", () -> output.share(result.image(), s(sale, "phone"), true),
                    "Print Bill", () -> output.print(result.image()));
            a.full(body, "Download PDF", false, () -> output.downloadPdf(result.image()));
            a.space(body, 7);
            a.full(body, "Done", true, back);
            if (n(sale, "refunded") == 0) a.full(body, "Record refund", false, () -> refund(id, back));
            ImageViewLayout.receipt(a, body, result.preview());
        });
    }

    private void refund(String id, Runnable back) {
        a.admin.authorize("Authorize refund", () -> {
            LinearLayout form = a.column();
            form.addView(a.text(a.t("Wallet payments return to the wallet. Return any external payment separately. Stock and redeemed rewards are restored when you confirm."),
                    14, MUTED, false));
            a.space(form, 12);
            EditText reason = a.field(form, "Refund reason", "", TEXT_INPUT);
            EditText cashier = a.field(form, "Cashier name", "", TEXT_INPUT);
            a.form("Record refund", form, "Confirm refund", dialog -> {
                String value = MainActivity.value(reason);
                String operator = MainActivity.value(cashier);
                if (value.isEmpty() || operator.isEmpty() || operator.length() > 80) { a.inform("Enter a refund reason and cashier name."); return; }
                dialog.dismiss();
                a.run(() -> { a.db.refund(id, value, operator); return true; }, ok -> receipt(id, back));
            });
        });
    }

    void history(String customer, Runnable back) {
        LinearLayout body = a.page("Bill History", "SALES", back, false);
        EditText search = a.field(body, "Search bill number or customer", "", TEXT_INPUT);
        long[] start = {0}, end = {Long.MAX_VALUE};
        String[] method = {""};
        boolean[] refunds = {false};
        LinearLayout list = a.column();
        Runnable refresh = () -> bills(list, customer, MainActivity.value(search), start[0], end[0], method[0], refunds[0], back, 50);
        a.buttons(body, "Filter dates", () -> {
            LinearLayout fields = a.column();
            EditText from = a.field(fields, "From (YYYY-MM-DD)", start[0] == 0 ? "" : Dates.format(start[0], "yyyy-MM-dd"), InputType.TYPE_CLASS_DATETIME);
            EditText to = a.field(fields, "Through (YYYY-MM-DD)", end[0] == Long.MAX_VALUE ? "" : Dates.format(end[0] - 1, "yyyy-MM-dd"), InputType.TYPE_CLASS_DATETIME);
            a.form("Filter dates", fields, "Apply", dialog -> {
                String first = MainActivity.value(from), last = MainActivity.value(to);
                long lower = first.isEmpty() ? 0 : Dates.parse(first);
                long upper = last.isEmpty() ? Long.MAX_VALUE : Dates.after(Dates.parse(last));
                if (lower >= upper) { a.inform("Check the date range."); return; }
                start[0] = lower; end[0] = upper; dialog.dismiss(); refresh.run();
            });
        }, "Payment filter", () -> a.choose("Payment filter", new String[]{"All methods", "Cash", "UPI", "Card", "Reward", WalletStore.METHOD},
                index -> { method[0] = index == 0 ? "" : index == 5 ? WalletStore.METHOD : METHODS[index - 1]; refresh.run(); }));
        a.full(body, "Refund history", false, () -> { refunds[0] = !refunds[0]; refresh.run(); });
        body.addView(list);
        refresh.run();
        a.search(search, value -> refresh.run());
    }

    private void bills(LinearLayout list, String customer, String search, long start, long end, String method, boolean refunds, Runnable back, int limit) {
        a.run(() -> a.db.query("SELECT s.*, (SELECT group_concat(method, ' + ') FROM payments WHERE sale=s.id) methods FROM sales s "
                + "WHERE (?='' OR customer=?) AND (instr(lower(number),lower(?))>0 OR instr(lower(name),lower(?))>0) "
                + "AND time>=? AND time<? AND (?=0 OR refunded=1) AND (?='' OR EXISTS(SELECT 1 FROM payments WHERE sale=s.id AND method=?)) "
                + "ORDER BY time DESC LIMIT ?", customer, customer, search, search, start, end, refunds ? 1 : 0, method, method, limit + 1), data -> {
            list.removeAllViews();
            if (data.isEmpty()) a.empty(list, "receipt", "No bills found", "Completed sales that match these filters will appear here.");
            for (JSONObject bill : data.subList(0, Math.min(limit, data.size()))) {
                LinearLayout tile = a.card(list);
                a.pair(tile, s(bill, "name"), Money.format(n(bill, "total"), s(bill, "currency")), true);
                tile.addView(a.mono(s(bill, "number"), 11, MUTED));
                a.space(tile, 7);
                a.pair(tile, Dates.format(n(bill, "time"), "dd MMM, HH:mm"), s(bill, "methods"), false);
                tile.addView(a.text(a.t(n(bill, "refunded") == 1 ? "Refunded" : "Payment received"), 12,
                        n(bill, "refunded") == 1 ? WARN : EMERALD, true));
                tile.setOnClickListener(view -> receipt(s(bill, "id"), () -> history(customer, back)));
                tile.setFocusable(true);
            }
            if (data.size() > limit) a.full(list, "Show more", false, () -> bills(list, customer, search, start, end, method, refunds, back, limit + 50));
        });
    }

    static final class ImageViewLayout {
        static void receipt(MainActivity a, LinearLayout body, Bitmap bitmap) {
            if (bitmap == null) return;
            var image = a.picture(bitmap, a.t("Image preview"), false);
            image.setAdjustViewBounds(true);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
            size.topMargin = a.dp(10);
            body.addView(image, size);
        }
    }
}
