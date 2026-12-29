package com.marketdesk.pos;

import android.widget.EditText;
import android.widget.LinearLayout;
import com.google.android.material.materialswitch.MaterialSwitch;
import org.json.JSONObject;
import java.util.function.Consumer;
import static com.marketdesk.pos.Json.*;
import static com.marketdesk.pos.MainActivity.*;

final class WalletUi {
    private static final String[] CHANNELS = {"Cash", "Verified UPI payment", "Verified external card payment"};
    private static final String[] METHODS = {"Cash", "UPI", "Card"};
    private final MainActivity a;
    private final Output output;

    WalletUi(MainActivity a) { this.a = a; output = new Output(a); }

    record External(String method, String reference, String cashier) {}

    void recharge(String id, Runnable done) {
        a.admin.authorize("Authorize wallet recharge", () -> {
            LinearLayout form = a.column();
            EditText amount = a.field(form, "Amount (INR)", "", DECIMAL);
            a.form("Add Balance", form, "Choose payment", dialog -> {
                try {
                    long value = Money.parse(MainActivity.value(amount));
                    if (value <= 0) { a.inform("Enter a positive recharge amount."); return; }
                    dialog.dismiss();
                    String operation = "recharge:" + Store.id();
                    chooseExternal(value, payment -> a.run(() -> {
                        a.db.wallets.recharge(id, value, payment.method(), payment.reference(), payment.cashier(), operation);
                        return true;
                    }, ok -> { a.inform("Recharge recorded."); done.run(); }));
                } catch (RuntimeException error) { a.inform("Check the recharge amount."); }
            });
        });
    }

    void setupPin(String id, boolean change, Runnable done) {
        a.admin.authorize("Authorize customer PIN setup", () -> {
            Consumer<WalletStore.Permit> set = permit -> {
                LinearLayout form = a.column();
                EditText pin = a.field(form, "New customer PIN", "", PASSWORD);
                EditText repeat = a.field(form, "Confirm customer PIN", "", PASSWORD);
                a.form("Set customer PIN", form, "Save PIN", dialog -> {
                    String value = MainActivity.value(pin);
                    if (!value.matches("[0-9]{6,8}") || !value.equals(MainActivity.value(repeat))) {
                        a.inform("Enter matching 6–8 digit PINs."); return;
                    }
                    submit(dialog, () -> { a.db.wallets.setPin(id, value, permit); return true; }, saved -> done.run());
                });
            };
            if (change) pin(id, "Confirm existing customer PIN", set);
            else set.accept(null);
        });
    }

    void pin(String id, String title, Consumer<WalletStore.Permit> granted) {
        LinearLayout form = a.column();
        EditText pin = a.field(form, "Customer PIN", "", PASSWORD);
        pin.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(8)});
        a.form(title, form, "Authorize", dialog -> {
            String value = MainActivity.value(pin);
            submit(dialog, () -> a.db.wallets.authorize(id, value), granted);
        });
    }

    void renew(String id, Runnable done) {
        a.admin.authorize("Authorize card renewal", () -> a.choose("Renew Card", WalletStore.TERMS, term ->
                a.run(() -> a.db.wallets.quoteRenewal(id, term), quote -> {
                    LinearLayout review = a.column();
                    a.pair(review, "Existing expiry", WalletStore.expiry(quote.oldExpiry()), false);
                    a.pair(review, "New expiry", WalletStore.expiry(quote.newExpiry()), false);
                    a.pair(review, "Renewal cost", Money.format(quote.price(), "INR"), true);
                    String operation = "renewal:" + Store.id();
                    a.form("Review renewal", review, quote.price() == 0 ? "Confirm renewal" : "Choose payment", dialog -> {
                        if (quote.price() == 0) {
                            submit(dialog, () -> { a.db.wallets.renew(id, quote, "No charge", "", "Store owner", null, operation); return true; },
                                    ok -> { a.inform("Card renewed."); done.run(); });
                            return;
                        }
                        dialog.dismiss();
                        a.choose("Renewal payment", new String[]{WalletStore.METHOD, CHANNELS[0], CHANNELS[1], CHANNELS[2]}, selection -> {
                            if (selection == 0) collectCashier("Renew from wallet", cashier -> pin(id, "Authorize wallet renewal", permit ->
                                    saveRenewal(id, quote, new External(WalletStore.METHOD, "", cashier), permit, operation, done)));
                            else external(quote.price(), METHODS[selection - 1], pay ->
                                    saveRenewal(id, quote, pay, null, operation, done));
                        });
                    });
                })));
    }

    void renewalFees() {
        a.admin.authorize("Authorize renewal pricing", () -> {
            LinearLayout form = a.column();
            EditText[] fields = new EditText[WalletStore.TERMS.length];
            for (int i = 0; i < fields.length; i++)
                fields[i] = a.field(form, WalletStore.TERMS[i] + " (INR)", Money.decimal(n(a.settings, "renewal" + i)), DECIMAL);
            a.form("Renewal prices", form, "Save prices", dialog -> {
                JSONObject copy = read(a.settings.toString());
                try {
                    for (int i = 0; i < fields.length; i++) put(copy, "renewal" + i, Money.parse(MainActivity.value(fields[i])));
                } catch (RuntimeException error) { a.inform("Check the renewal prices."); return; }
                submit(dialog, () -> { a.db.saveSettings(copy); return copy; }, next -> {
                    a.settings = next;
                    a.inform("Renewal prices saved.");
                });
            });
        });
    }

    void history(String id, String number, Runnable back) {
        LinearLayout body = a.page("Wallet Transaction History", "CUSTOMER WALLET", back, false);
        EditText search = a.field(body, "Search transaction, reference, invoice or cashier", "", TEXT_INPUT);
        String[] filter = {""};
        int[] limit = {40};
        LinearLayout list = a.column();
        Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            String text = MainActivity.value(search);
            String type = filter[0];
            int page = limit[0];
            a.run(() -> a.db.wallets.history(id, type, text, page + 1), entries -> {
                if (!text.equals(MainActivity.value(search)) || !type.equals(filter[0]) || page != limit[0]) return;
                list.removeAllViews();
                for (JSONObject entry : entries.subList(0, Math.min(page, entries.size()))) renderEntry(list, entry);
                if (entries.isEmpty()) list.addView(a.text("No matching transactions", 16, MUTED, false));
                if (entries.size() > page) a.full(list, "Show more", false, () -> {
                    limit[0] += 40;
                    refresh[0].run();
                });
            });
        };
        a.buttons(body, "Transaction filter", () -> a.choose("Transaction filter",
                new String[]{"All", "Recharge", "Purchase", "Renewal", "Refund"}, selection -> {
                    filter[0] = new String[]{"", "Recharge", "Purchase", "Renewal", "Refund"}[selection];
                    limit[0] = 40;
                    refresh[0].run();
                }), "Export history PDF", () -> {
            String type = filter[0], text = MainActivity.value(search);
            a.run(() -> Artwork.walletHistory(a, number, a.db.wallets.history(id, type, text, -1)), output::downloadPdf);
        });
        body.addView(list);
        a.search(search, ignored -> { limit[0] = 40; refresh[0].run(); });
        refresh[0].run();
    }

    private void renderEntry(LinearLayout list, JSONObject entry) {
        LinearLayout card = a.card(list);
        a.pair(card, s(entry, "kind"), Money.format(n(entry, "amount"), "INR"), true);
        a.pair(card, "Customer", s(entry, "name"), false);
        a.pair(card, "Date and time", Dates.format(n(entry, "time"), "dd MMM yyyy HH:mm:ss z"), false);
        a.pair(card, "Previous balance", Money.format(n(entry, "before_balance"), "INR"), false);
        a.pair(card, "Remaining balance", Money.format(n(entry, "after_balance"), "INR"), false);
        a.pair(card, "Cashier", s(entry, "cashier"), false);
        a.pair(card, "Status", s(entry, "status"), false);
        a.pair(card, "Payment method", s(entry, "method"), false);
        if (!s(entry, "invoice").isEmpty()) a.pair(card, "Invoice", s(entry, "invoice"), false);
        if (!s(entry, "reference").isEmpty()) a.pair(card, "Reference", s(entry, "reference"), false);
        card.addView(a.mono(s(entry, "id"), 12, MUTED));
    }

    void chooseExternal(long amount, Consumer<External> accepted) {
        a.choose("Payment received", CHANNELS, i -> external(amount, METHODS[i], accepted));
    }

    void external(long amount, String method, Consumer<External> accepted) {
        if (method.equals("UPI") && !s(a.settings, "upi").isEmpty()) {
            String request = "MDW" + Store.id().replace("-", "").substring(0, 22);
            try {
                String uri = Codes.upi(s(a.settings, "upi"), s(a.settings, "name"), amount, request);
                a.run(() -> Codes.qr(uri, 540), qr -> externalForm(amount, method, qr, accepted));
            } catch (RuntimeException error) { a.inform(error.getMessage()); }
        } else externalForm(amount, method, null, accepted);
    }

    private void externalForm(long amount, String method, android.graphics.Bitmap qr, Consumer<External> accepted) {
        LinearLayout form = a.column();
        a.pair(form, "Amount received", Money.format(amount, "INR"), true);
        if (qr != null) {
            var photo = a.picture(qr, "UPI payment QR", false);
            photo.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            form.addView(photo, new LinearLayout.LayoutParams(-1, a.dp(195)));
        }
        EditText cashier = a.field(form, "Cashier name", "", TEXT_INPUT);
        EditText reference = method.equals("Cash") ? null : a.field(form, "Approved payment reference", "", TEXT_INPUT);
        String attestation = switch (method) {
            case "UPI" -> "I verified the credit in the store's merchant account.";
            case "Card" -> "I verified the approved payment on the external terminal.";
            default -> "I counted and received the cash.";
        };
        MaterialSwitch confirmed = a.catalog.switchControl(form, attestation, false);
        a.form("Confirm actual payment", form, "Confirm payment received", dialog -> {
            String name = MainActivity.value(cashier);
            String ref = reference == null ? "" : MainActivity.value(reference);
            if (name.isEmpty() || name.length() > 80 || !confirmed.isChecked()
                    || reference != null && !ref.matches("[A-Za-z0-9/-]{6,64}")) {
                a.inform("Confirm receipt and enter the cashier name and approved reference."); return;
            }
            dialog.dismiss();
            accepted.accept(new External(method, ref, name));
        });
    }

    void collectCashier(String title, Consumer<String> accepted) {
        LinearLayout form = a.column();
        EditText cashier = a.field(form, "Cashier name", "", TEXT_INPUT);
        a.form(title, form, "Continue", dialog -> {
            String name = MainActivity.value(cashier);
            if (name.isEmpty() || name.length() > 80) { a.inform("Enter the cashier name."); return; }
            dialog.dismiss();
            accepted.accept(name);
        });
    }

    private void saveRenewal(String id, WalletStore.Renewal quote, External pay, WalletStore.Permit permit, String operation, Runnable done) {
        a.run(() -> {
            a.db.wallets.renew(id, quote, pay.method(), pay.reference(), pay.cashier(), permit, operation);
            return true;
        }, ok -> { a.inform("Card renewed."); done.run(); });
    }

    private <T> void submit(androidx.appcompat.app.AlertDialog dialog, MainActivity.Task<T> work, Consumer<T> success) {
        var button = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE);
        button.setEnabled(false);
        a.run(work, result -> {
            if (dialog.isShowing()) {
                dialog.dismiss();
                success.accept(result);
            }
        }, failure -> {
            button.setEnabled(true);
            if (dialog.isShowing()) a.inform(failure);
        });
    }
}
