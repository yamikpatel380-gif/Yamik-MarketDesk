package com.marketdesk.pos;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import androidx.sqlite.db.SupportSQLiteDatabase;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static com.marketdesk.pos.Json.*;

final class Store {
    static final String WALK_IN = "Walk-in customer";
    private static final String[] TABLES = {"settings", "categories", "products", "customers", "sales", "items",
            "payments", "cards", "rewards", "adjustments", "refunds", "receipts", "drafts", "alternate_barcodes", "crm_people", "crm_deals", "crm_tasks", "wallet_accounts", "wallet_entries"};
    private final SupportSQLiteDatabase db;
    final WalletStore wallets = new WalletStore(this);

    Store(MarketDb database) { db = database.getOpenHelper().getWritableDatabase(); }

    interface Work<T> { T run(); }

    <T> T transaction(Work<T> work) {
        db.beginTransaction();
        try {
            T result = work.run();
            db.setTransactionSuccessful();
            return result;
        } finally { db.endTransaction(); }
    }

    List<JSONObject> query(String sql, Object... args) {
        List<JSONObject> result = new ArrayList<>();
        try (Cursor cursor = db.query(sql, args)) {
            while (cursor.moveToNext()) {
                JSONObject row = obj();
                for (int i = 0; i < cursor.getColumnCount(); i++) {
                    String key = cursor.getColumnName(i);
                    switch (cursor.getType(i)) {
                        case Cursor.FIELD_TYPE_INTEGER -> put(row, key, cursor.getLong(i));
                        case Cursor.FIELD_TYPE_STRING -> put(row, key, cursor.getString(i));
                        case Cursor.FIELD_TYPE_NULL -> put(row, key, null);
                        default -> throw new IllegalArgumentException("Unexpected data type.");
                    }
                }
                result.add(row);
            }
        }
        return result;
    }

    JSONObject one(String sql, Object... args) {
        List<JSONObject> result = query(sql, args);
        return result.isEmpty() ? obj() : result.get(0);
    }

    long count(String sql, Object... args) { return n(one(sql, args), "value"); }

    private static ContentValues values(JSONObject row) {
        ContentValues values = new ContentValues();
        row.keys().forEachRemaining(key -> {
            Object value = row.opt(key);
            if (value == null || value == JSONObject.NULL) values.putNull(key);
            else if (value instanceof Number number) values.put(key, number.longValue());
            else if (value instanceof String string) values.put(key, string);
            else throw new IllegalArgumentException("Invalid column value.");
        });
        return values;
    }

    void insert(String table, JSONObject row) { db.insert(table, SQLiteDatabase.CONFLICT_ABORT, values(row)); }

    void update(String table, String id, JSONObject row) {
        db.update(table, SQLiteDatabase.CONFLICT_ABORT, values(row), "id=?", new Object[]{id});
    }

    static String id() { return UUID.randomUUID().toString(); }
    static long now() { return System.currentTimeMillis(); }

    JSONObject settings() {
        String data = s(one("SELECT data FROM settings WHERE id='store'"), "data");
        return data.isEmpty() ? obj("currency", "INR", "template", 0, "loyalty", 1, "loyaltyCount", 10,
                "loyaltyRate", 500, "loyaltyMax", 0, "autolock", 5, "sound", 1, "vibrate", 1,
                "reward", 1, "language", "en", "thankyou", "Thank you for shopping with us!") : read(data);
    }

    void saveSettings(JSONObject settings) {
        db.insert("settings", SQLiteDatabase.CONFLICT_REPLACE, values(obj("id", "store", "data", settings.toString())));
    }

    long lockedUntil() {
        return Long.parseLong(one("SELECT data FROM settings WHERE id='lockUntil'").optString("data", "0"));
    }

    boolean authenticate(String pin) {
        return transaction(() -> {
            if (lockedUntil() > now()) return false;
            boolean correct = Secrets.matches(pin, s(settings(), "pin"));
            int failures = Integer.parseInt(one("SELECT data FROM settings WHERE id='pinFailures'").optString("data", "0"));
            failures = correct ? 0 : failures + 1;
            long delay = failures < 5 ? 0 : Math.min(900_000L, 30_000L << Math.min(5, failures - 5));
            db.insert("settings", SQLiteDatabase.CONFLICT_REPLACE, values(obj("id", "pinFailures", "data", "" + failures)));
            db.insert("settings", SQLiteDatabase.CONFLICT_REPLACE, values(obj("id", "lockUntil", "data", "" + (delay == 0 ? 0 : now() + delay))));
            return correct;
        });
    }

    JSONObject product(String id) { return one("SELECT * FROM products WHERE id=?", id); }

    private JSONObject exactBarcodeOwner(String code) {
        return one("SELECT id,name,archived FROM products WHERE barcode=? "
                + "UNION ALL SELECT p.id,p.name,p.archived FROM alternate_barcodes a JOIN products p ON a.product=p.id "
                + "WHERE a.barcode=? LIMIT 1", code, code);
    }

    JSONObject barcodeOwner(String value) {
        String code = ProductCode.clean(value);
        if (code.isEmpty()) return obj();
        JSONObject found = exactBarcodeOwner(code);
        if (found.length() > 0) return found;
        Map<String, JSONObject> matches = gtinOwners(ProductCode.gtin(code));
        require(matches.size() < 2, "This product code matches more than one product. Review the linked barcodes.");
        return matches.isEmpty() ? obj() : matches.values().iterator().next();
    }

    JSONObject barcode(String value) {
        JSONObject owner = barcodeOwner(value);
        return owner.length() > 0 && n(owner, "archived") == 0 ? product(s(owner, "id")) : obj();
    }

    private Map<String, JSONObject> gtinOwners(String gtin) {
        Map<String, JSONObject> matches = new LinkedHashMap<>();
        if (gtin.isEmpty()) return matches;
        // Use the digits without GTIN padding to find both printed barcodes and QR payloads.
        String digits = gtin.replaceFirst("^0+", "");
        for (JSONObject owner : query("SELECT id,name,archived,barcode FROM products WHERE instr(barcode,?)>0 "
                + "UNION ALL SELECT p.id,p.name,p.archived,b.barcode FROM alternate_barcodes b JOIN products p ON p.id=b.product "
                + "WHERE instr(b.barcode,?)>0", digits, digits)) {
            if (ProductCode.gtin(s(owner, "barcode")).equals(gtin)) matches.putIfAbsent(s(owner, "id"), owner);
        }
        return matches;
    }

    private static String checkedBarcode(String value) {
        String code = ProductCode.clean(value);
        require(code.length() <= ProductCode.MAX_LENGTH, ProductCode.TOO_LONG);
        return code;
    }

    private void requireAvailableBarcode(String product, String code) {
        JSONObject owner = exactBarcodeOwner(code);
        require(owner.length() == 0 || s(owner, "id").equals(product), "This barcode belongs to another product.");
        for (String existing : gtinOwners(ProductCode.gtin(code)).keySet())
            require(existing.equals(product), "This barcode belongs to another product.");
    }

    List<JSONObject> alternateBarcodes(String product) {
        return query("SELECT barcode FROM alternate_barcodes WHERE product=? ORDER BY rowid", product);
    }

    boolean linkBarcode(String productId, String submitted) {
        String code = checkedBarcode(submitted);
        require(!code.isEmpty(), "Enter a barcode number.");
        return transaction(() -> {
            JSONObject p = product(productId);
            require(p.length() > 0 && n(p, "archived") == 0, "Select an active product.");
            JSONObject owner = barcodeOwner(code);
            if (s(owner, "id").equals(productId)) return false;
            requireAvailableBarcode(productId, code);
            if (p.isNull("barcode")) update("products", productId, obj("barcode", code));
            else insert("alternate_barcodes", obj("barcode", code, "product", productId));
            return true;
        });
    }

    void removeBarcode(String productId, String code) {
        transaction(() -> {
            JSONObject p = product(productId);
            if (s(p, "barcode").equalsIgnoreCase(code)) {
                update("products", productId, obj("barcode", promoteBarcode(productId)));
            } else {
                deleteAlternateBarcode(productId, code);
            }
            return null;
        });
    }

    private Object promoteBarcode(String productId) {
        JSONObject alternate = one("SELECT barcode FROM alternate_barcodes WHERE product=? ORDER BY rowid LIMIT 1", productId);
        if (alternate.length() == 0) return null;
        String code = s(alternate, "barcode");
        deleteAlternateBarcode(productId, code);
        return code;
    }

    private void deleteAlternateBarcode(String productId, String code) {
        db.execSQL("DELETE FROM alternate_barcodes WHERE product=? AND barcode=?", new Object[]{productId, code});
    }

    String newBarcode() {
        for (;;) {
            String value = "MD-" + String.format(Locale.US, "%012d", Math.floorMod(Secrets.RANDOM.nextLong(), 1_000_000_000_000L));
            if (exactBarcodeOwner(value).length() == 0) return value;
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }

    void productSave(JSONObject p, boolean newProduct) {
        transaction(() -> {
            saveProduct(p, newProduct);
            return null;
        });
    }

    private void saveProduct(JSONObject p, boolean newProduct) {
        require(!s(p, "name").trim().isEmpty(), "Enter a product name.");
        require(n(p, "stock") >= 0 && n(p, "stock") <= 10_000_000 && n(p, "threshold") >= 0 && n(p, "tax") <= 10_000,
                "Check the stock, threshold and tax values.");
        String code = checkedBarcode(s(p, "barcode"));
        String id = s(p, "id");
        JSONObject old = product(id);
        if (!code.isEmpty()) {
            if (!code.equalsIgnoreCase(s(old, "barcode"))) requireAvailableBarcode(id, code);
            deleteAlternateBarcode(id, code);
        }
        Object barcode = code.isEmpty() ? (newProduct ? null : promoteBarcode(id)) : code;
        put(p, "barcode", barcode);
        String category = s(p, "category").trim();
        if (category.isEmpty()) category = "Uncategorized";
        put(p, "category", category);
        db.insert("categories", SQLiteDatabase.CONFLICT_IGNORE, values(obj("name", category)));
        long previous = n(old, "stock");
        if (newProduct) insert("products", p);
        else update("products", id, p);
        if (n(p, "stock") != previous) adjustment(p, n(p, "stock") - previous, n(p, "stock"), newProduct ? "Opening stock" : "Product edited");
    }

    void importProducts(List<JSONObject> products) {
        transaction(() -> {
            for (JSONObject product : products) saveProduct(product, true);
            return null;
        });
    }

    void adjust(String id, long delta, String reason) {
        transaction(() -> {
            JSONObject p = product(id);
            require(p.length() > 0, "Product unavailable.");
            long balance = Math.addExact(n(p, "stock"), delta);
            require(balance >= 0 && balance <= 10_000_000, "This adjustment would put stock outside its supported range.");
            update("products", id, obj("stock", balance));
            if (delta != 0) adjustment(p, delta, balance, reason);
            return null;
        });
    }

    private void adjustment(JSONObject p, long delta, long balance, String reason) {
        insert("adjustments", obj("id", id(), "product", s(p, "id"), "name", s(p, "name"),
                "time", now(), "change_amount", delta, "balance", balance, "reason", reason));
    }

    JSONObject customerByMobile(String mobile) {
        String digits = mobile.replaceAll("[^0-9]", "");
        if (digits.length() < 7) return obj();
        List<JSONObject> matches = query("SELECT * FROM customers WHERE "
                + "replace(replace(replace(replace(replace(phone,'+',''),' ',''),'-',''),'(',''),')','')=? LIMIT 2", digits);
        if (matches.size() > 1) throw new IllegalArgumentException("Several profiles match. Select the customer by name.");
        return matches.isEmpty() ? obj() : matches.get(0);
    }

    long membershipPoints(JSONObject customer) {
        return count("SELECT COUNT(*) value FROM sales WHERE customer=? AND refunded=0 AND time>=?",
                s(customer, "id"), n(customer, "joined"));
    }

    JSONObject customer(String id) { return one("SELECT * FROM customers WHERE id=?", id); }

    void deleteCustomer(String id) {
        transaction(() -> {
            require(wallets.account(id).length() == 0, "A Customer Wallet profile cannot be deleted. Freeze the card instead.");
            JSONObject card = customerCard(id);
            if (card.length() > 0) ledger(s(card, "id"), "", "Customer deleted", -n(card, "balance"), 0);
            db.execSQL("UPDATE sales SET customer='', name=?, phone='' WHERE customer=?", new Object[]{WALK_IN, id});
            db.execSQL("DELETE FROM customers WHERE id=?", new Object[]{id});
            return null;
        });
    }

    long purchases(String customer) {
        return customer.isEmpty() ? 0 : count("SELECT COUNT(*) value FROM sales WHERE customer=? AND refunded=0", customer);
    }

    long rewardPurchases(String customer) {
        return customer.isEmpty() ? 0 : count("SELECT COUNT(*) value FROM sales WHERE customer=? AND currency='INR' AND refunded=0", customer);
    }

    JSONObject customerCard(String customer) { return one("SELECT * FROM cards WHERE customer=?", customer); }

    record Quote(JSONArray items, long subtotal, long discount, long tax, long total, long cost, long loyalty) {}
    record Completion(String id, String number, String issuedCode) {}

    Quote quote(JSONObject draft, JSONObject settings) {
        JSONArray lines = new JSONArray();
        List<JSONObject> pending = new ArrayList<>();
        long subtotal = 0, discount = 0, cost = 0, eligibleBase = 0;
        JSONObject cart = child(draft, "cart");
        String customer = s(draft, "customer");
        boolean eligible = n(settings, "loyalty") == 1 && !customer.isEmpty()
                && purchases(customer) >= n(settings, "loyaltyCount");
        for (var keys = cart.keys(); keys.hasNext();) {
            String product = keys.next();
            JSONObject p = product(product), request = child(cart, product);
            require(p.length() > 0 && n(p, "archived") == 0, "Remove the unavailable product from the cart.");
            long qty = n(request, "quantity");
            require(qty <= n(p, "stock"), "Insufficient stock for " + s(p, "name") + ".");
            SalesMath.Line line = SalesMath.line(n(p, "price"), n(p, "cost"), qty, n(request, "discount"));
            boolean included = eligible && child(read(s(p, "data")), "options").optBoolean("loyalty", true);
            if (included) eligibleBase = Math.addExact(eligibleBase, line.afterItem());
            subtotal = Math.addExact(subtotal, line.gross());
            discount = Math.addExact(discount, line.itemDiscount());
            cost = Math.addExact(cost, line.cost());
            pending.add(obj("product", product, "name", s(p, "name"), "quantity", qty,
                    "price", n(p, "price"), "cost", n(p, "cost"), "discount", line.itemDiscount(),
                    "base", line.afterItem(), "eligible", included, "taxRate", n(p, "tax")));
        }
        long loyalty = Money.percent(eligibleBase, n(settings, "loyaltyRate"));
        if (n(settings, "loyaltyMax") > 0) loyalty = Math.min(loyalty, n(settings, "loyaltyMax"));
        long running = 0, allocated = 0, tax = 0;
        for (JSONObject line : pending) {
            if (line.optBoolean("eligible")) running += n(line, "base");
            long next = SalesMath.allocate(loyalty, running, eligibleBase);
            long lineLoyalty = next - allocated;
            allocated = next;
            long net = n(line, "base") - lineLoyalty;
            long lineTax = Money.percent(net, n(line, "taxRate"));
            tax = Math.addExact(tax, lineTax);
            line.remove("base");
            line.remove("eligible");
            line.remove("taxRate");
            put(line, "tax", lineTax);
            put(line, "loyalty", lineLoyalty);
            put(line, "total", net + lineTax);
            lines.put(line);
        }
        long total = Math.addExact(subtotal - discount - loyalty, tax);
        require(total <= Money.LIMIT, "Bill exceeds the supported maximum.");
        return new Quote(lines, subtotal, discount + loyalty, tax, total, cost, loyalty);
    }

    void validateReward(String customer, String number, String code, long amount) {
        if (amount == 0) return;
        JSONObject card = customerCard(customer);
        require(amount > 0 && card.length() > 0 && n(card, "frozen") == 0 && n(card, "balance") >= amount
                && s(card, "number").equals(number) && s(card, "currency").equals(s(settings(), "currency")),
                "Check the reward card, code and balance.");
        String key = "rewardAuth-" + s(card, "id");
        boolean correct = transaction(() -> {
            String previous = s(one("SELECT data FROM settings WHERE id=?", key), "data");
            JSONObject attempts = previous.isEmpty() ? obj() : read(previous);
            if (n(attempts, "until") > now()) return false;
            boolean match = Secrets.matches(code, s(card, "secret"));
            long failures = match ? 0 : n(attempts, "failures") + 1;
            long delay = failures < 5 ? 0 : Math.min(900_000L, 30_000L << Math.min(5, failures - 5));
            db.insert("settings", SQLiteDatabase.CONFLICT_REPLACE, values(obj("id", key, "data",
                    obj("failures", failures, "until", delay == 0 ? 0 : now() + delay).toString())));
            return match;
        });
        require(correct, "Store redemption code did not match or is locked after repeated attempts.");
    }

    Completion complete(JSONObject draft, Quote reviewed, String method, long received,
                        String cardNumber, String cardCode, long reward, String reference) {
        return complete(draft, reviewed, method, received, cardNumber, cardCode, reward, reference, null);
    }

    Completion complete(JSONObject draft, Quote reviewed, String method, long received,
                        String cardNumber, String cardCode, long reward, String reference, WalletStore.Plan wallet) {
        JSONObject prior = one("SELECT id,number FROM sales WHERE id=?", s(draft, "id"));
        if (prior.length() > 0) return new Completion(s(prior, "id"), s(prior, "number"), "");
        if (reward > 0) validateReward(s(draft, "customer"), cardNumber, cardCode, reward);
        return transaction(() -> {
            String id = s(draft, "id");
            JSONObject completed = one("SELECT id,number FROM sales WHERE id=?", id);
            if (completed.length() > 0) return new Completion(id, s(completed, "number"), "");
            JSONObject settings = settings();
            Quote quote = quote(draft, settings);
            require(quote.items().length() > 0, "Add products before checkout.");
            require(quote.total() == reviewed.total() && quote.items().toString().equals(reviewed.items().toString()),
                    "The cart changed. Review the current checkout amount.");
            require(reward >= 0 && reward <= quote.total(), "Reward exceeds the bill amount.");
            String customerId = s(draft, "customer");
            JSONObject customer = customer(customerId);
            require(customerId.isEmpty() || customer.length() > 0, "Choose an available customer.");
            JSONObject card = customerCard(customerId);
            long balance = n(card, "balance");
            String currency = s(settings, "currency");
            if (reward > 0) {
                require(card.length() > 0 && s(card, "currency").equals(currency) && n(card, "frozen") == 0
                        && s(card, "number").equals(cardNumber) && balance >= reward, "Check the reward card, code and balance.");
            }
            long prepaid = wallet == null ? 0 : wallet.amount();
            require(wallet == null || (currency.equals("INR") && reward == 0 && prepaid > 0 && prepaid <= quote.total()),
                    "Wallet payments require an INR bill and a valid wallet amount.");
            long due = quote.total() - reward - prepaid;
            require(java.util.Arrays.asList("Cash", "UPI", "Card", "Reward", WalletStore.METHOD).contains(method)
                    && (!method.equals("Reward") || due == 0 && reward > 0)
                    && (!method.equals(WalletStore.METHOD) || wallet != null && due == 0)
                    && (wallet == null || due == 0 && method.equals(WalletStore.METHOD)
                    || due > 0 && (method.equals("Cash") || method.equals("UPI"))), "Select a payment method.");
            if (method.equals("Cash")) require(received >= due, "Cash received is insufficient.");
            if (method.equals("UPI")) require(currency.equals("INR") && !s(settings, "upi").isEmpty() && !reference.isEmpty(),
                    "UPI requires an INR bill, a merchant UPI ID and a reference.");
            String number = "MD-" + id.replace("-", "").toUpperCase(Locale.US);
            String cardId = s(card, "id");
            long time = now();
            insert("sales", obj("id", id, "number", number, "time", time, "customer", customerId,
                    "name", customer.optString("name", WALK_IN), "phone", s(customer, "phone"), "currency", currency,
                    "subtotal", quote.subtotal(), "discount", quote.discount(), "tax", quote.tax(), "total", quote.total(),
                    "cost", quote.cost(), "refunded", 0, "card", cardId, "reward", reward, "balance", balance - reward));
            for (JSONObject line : rows(quote.items())) {
                String product = s(line, "product");
                JSONObject p = product(product);
                long change = -n(line, "quantity");
                long stock = n(p, "stock") + change;
                put(line, "sale", id);
                put(line, "id", id());
                insert("items", line);
                update("products", product, obj("stock", stock));
                adjustment(p, change, stock, number);
            }
            if (reward > 0) {
                balance -= reward;
                update("cards", cardId, obj("balance", balance));
                ledger(cardId, id, "Redeemed", -reward, balance);
                payment(id, "Reward", reward, 0, 0, s(card, "number"));
            }
            JSONObject walletEntry = obj();
            if (wallet != null) {
                walletEntry = wallets.purchase(customerId, wallet, number, id, method);
                payment(id, WalletStore.METHOD, prepaid, 0, 0, s(walletEntry, "id"));
            }
            if (!method.equals("Reward") && !method.equals(WalletStore.METHOD)) {
                payment(id, method, due, method.equals("Cash") ? received : 0,
                        method.equals("Cash") ? received - due : 0, reference);
            }
            JSONObject snapshot = obj();
            for (String key : java.util.Arrays.asList("name", "address", "phone", "email", "gst", "logo", "template", "accent", "thankyou", "receiptQr"))
                put(snapshot, key, settings.opt(key));
            put(snapshot, "membership", s(customer, "membership"));
            if (wallet != null) {
                put(snapshot, "membership", WalletStore.masked(s(wallets.account(customerId), "number")));
                put(snapshot, "wallet", walletEntry);
                put(snapshot, "pointsEarned", n(customer, "joined") <= time ? 1 : 0);
            }
            put(snapshot, "loyaltyPoints", s(customer, "membership").isEmpty() ? 0 : membershipPoints(customer));
            insert("receipts", obj("id", id(), "sale", id, "data", snapshot.toString()));
            String issuedCode = "";
            if (!customerId.isEmpty() && currency.equals("INR") && n(settings, "reward") != 0 && card.length() == 0
                    && rewardPurchases(customerId) >= 15) {
                issuedCode = Secrets.code();
                cardId = issueCard(customerId, id, issuedCode);
                update("sales", id, obj("card", cardId, "balance", 20_000));
            }
            db.execSQL("DELETE FROM drafts WHERE id=?", new Object[]{id});
            return new Completion(id, number, issuedCode);
        });
    }

    private void payment(String sale, String method, long amount, long received, long change, String reference) {
        insert("payments", obj("id", id(), "sale", sale, "method", method, "amount", amount,
                "received", received, "change_due", change, "reference", reference));
    }

    private String issueCard(String customer, String sale, String code) {
        String number;
        do { number = String.format(Locale.US, "%010d", Math.floorMod(Secrets.RANDOM.nextLong(), 10_000_000_000L)); }
        while (count("SELECT COUNT(*) value FROM cards WHERE number=?", number) > 0);
        String id = id();
        insert("cards", obj("id", id, "number", number, "customer", customer, "secret", Secrets.hash(code),
                "currency", "INR", "time", now(), "balance", 20_000, "frozen", 0));
        ledger(id, sale, "Issued", 20_000, 20_000);
        return id;
    }

    private void ledger(String card, String sale, String type, long amount, long balance) {
        insert("rewards", obj("id", id(), "card", card, "sale", sale, "type", type,
                "time", now(), "amount", amount, "balance", balance));
    }

    void rewardAdjust(String id, long delta, String reason) {
        transaction(() -> {
            JSONObject card = one("SELECT * FROM cards WHERE id=?", id);
            long balance = Math.addExact(n(card, "balance"), delta);
            require(card.length() > 0 && balance >= 0 && balance <= Money.LIMIT, "Reward balance would be outside its supported range.");
            update("cards", id, obj("balance", balance));
            ledger(id, "", reason, delta, balance);
            return null;
        });
    }

    void freeze(String id, boolean frozen) {
        transaction(() -> {
            JSONObject card = one("SELECT * FROM cards WHERE id=?", id);
            require(card.length() > 0, "Reward card unavailable.");
            update("cards", id, obj("frozen", frozen ? 1 : 0));
            ledger(id, "", frozen ? "Frozen" : "Unfrozen", 0, n(card, "balance"));
            return null;
        });
    }

    String resetCode(String id) {
        return transaction(() -> {
            JSONObject card = one("SELECT * FROM cards WHERE id=?", id);
            require(card.length() > 0, "Reward card unavailable.");
            String code = Secrets.code();
            update("cards", id, obj("secret", Secrets.hash(code)));
            db.execSQL("DELETE FROM settings WHERE id=?", new Object[]{"rewardAuth-" + id});
            ledger(id, "", "Redemption code replaced", 0, n(card, "balance"));
            return code;
        });
    }

    void refund(String id, String reason) { refund(id, reason, "Store owner"); }

    void refund(String id, String reason, String cashier) {
        transaction(() -> {
            JSONObject sale = one("SELECT * FROM sales WHERE id=?", id);
            require(sale.length() > 0 && n(sale, "refunded") == 0 && !reason.trim().isEmpty(), "Enter a reason for an unrefunded bill.");
            for (JSONObject line : query("SELECT * FROM items WHERE sale=?", id)) {
                JSONObject p = product(s(line, "product"));
                require(p.length() > 0, "A product required by this refund is missing.");
                long stock = n(p, "stock") + n(line, "quantity");
                update("products", s(p, "id"), obj("stock", stock));
                adjustment(p, n(line, "quantity"), stock, "Refund " + s(sale, "number"));
            }
            String cardId = s(sale, "card");
            JSONObject card = one("SELECT * FROM cards WHERE id=?", cardId);
            long reward = n(sale, "reward");
            if (reward > 0 && card.length() > 0) {
                long balance = n(card, "balance") + reward;
                update("cards", cardId, obj("balance", balance));
                ledger(cardId, id, "Refund returned", reward, balance);
            }
            wallets.reverse(sale, cashier);
            update("sales", id, obj("refunded", 1));
            insert("refunds", obj("id", id(), "sale", id, "time", now(), "amount", n(sale, "total"), "reason", reason));
            return null;
        });
    }

    List<JSONObject> dailyProductSales(long[] days) {
        Object[] arguments = new Object[(days.length - 1) * 3];
        for (int day = 0; day < days.length - 1; day++) {
            arguments[day * 3] = day;
            arguments[day * 3 + 1] = days[day];
            arguments[day * 3 + 2] = days[day + 1];
        }
        String ranges = android.text.TextUtils.join(",", Collections.nCopies(days.length - 1, "(?,?,?)"));
        return query("WITH days(day_index, starts, ends) AS (VALUES " + ranges + ") "
                + "SELECT i.product, d.day_index, SUM(i.quantity) units FROM days d "
                + "JOIN sales s ON s.time>=d.starts AND s.time<d.ends AND s.refunded=0 "
                + "JOIN items i ON i.sale=s.id JOIN products p ON p.id=i.product AND p.archived=0 "
                + "GROUP BY i.product, d.day_index", arguments);
    }

    void hold(JSONObject draft) {
        db.insert("drafts", SQLiteDatabase.CONFLICT_REPLACE, values(obj("id", s(draft, "id"), "data", draft.toString(), "time", now())));
    }

    void removeDraft(String id) { db.execSQL("DELETE FROM drafts WHERE id=?", new Object[]{id}); }

    JSONObject backup() {
        return transaction(() -> {
            JSONObject data = obj("format", 5);
            for (String table : TABLES) put(data, table, new JSONArray(query("SELECT * FROM " + table)));
            return data;
        });
    }

    private static boolean tableInBackup(String table, long format) {
        if (table.startsWith("wallet_")) return format >= 5;
        if (table.startsWith("crm_")) return format >= 3;
        return !table.equals("alternate_barcodes") || format >= 2;
    }

    private static boolean sameBackupRow(JSONObject left, JSONObject right) {
        if (left.length() != right.length()) return false;
        var keys = left.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (!java.util.Objects.equals(left.optString(key, null), right.optString(key, null))) return false;
        }
        return true;
    }

    void restore(JSONObject data) {
        long format = n(data, "format");
        require(format >= 1 && format <= 5, "Unsupported MarketDesk backup version.");
        for (String table : TABLES) {
            if (!tableInBackup(table, format)) continue;
            require(data.optJSONArray(table) != null, "Missing backup table " + table + ".");
        }
        transaction(() -> {
            if (count("SELECT COUNT(*) value FROM wallet_entries") > 0) {
                for (String table : new String[]{"wallet_entries", "wallet_accounts"}) {
                    require(tableInBackup(table, format), "This backup predates wallet activity on this device.");
                    var incoming = new java.util.HashMap<String, JSONObject>();
                    for (JSONObject row : rows(array(data, table))) incoming.put(s(row, "id"), row);
                    for (JSONObject row : query("SELECT * FROM " + table)) {
                        JSONObject saved = incoming.get(s(row, "id"));
                        require(saved != null && sameBackupRow(row, saved), "This backup would replace current wallet records.");
                    }
                }
            }
            for (int i = TABLES.length - 1; i >= 0; i--) db.execSQL("DELETE FROM " + TABLES[i]);
            for (String table : TABLES) {
                if (!tableInBackup(table, format)) continue;
                for (JSONObject row : rows(array(data, table))) insert(table, row);
            }
            require(count("SELECT COUNT(*) value FROM alternate_barcodes a JOIN products p ON a.barcode=p.barcode") == 0,
                    "Backup contains a duplicate barcode.");
            require(count("SELECT COUNT(*) value FROM products WHERE stock<0 OR price<0 OR cost<0") == 0, "Backup contains invalid stock or prices.");
            require(count("SELECT COUNT(*) value FROM cards WHERE balance<0") == 0, "Backup contains an invalid reward balance.");
            require(count("SELECT COUNT(*) value FROM wallet_entries WHERE amount<0 OR before_balance<0 OR after_balance<0 "
                    + "OR status!='Completed' OR kind NOT IN ('Recharge','Purchase','Renewal','Refund') "
                    + "OR after_balance-before_balance != CASE WHEN kind IN ('Recharge','Refund') THEN amount "
                    + "WHEN kind='Purchase' OR kind='Renewal' AND method='MarketDesk Wallet' THEN -amount ELSE 0 END") == 0,
                    "Backup contains an invalid wallet transaction.");
            require(count("SELECT COUNT(*) value FROM wallet_accounts w WHERE balance<0 OR balance>?"
                    + " OR balance!=COALESCE((SELECT e.after_balance FROM wallet_entries e WHERE e.wallet=w.id "
                    + "ORDER BY rowid DESC LIMIT 1),0)", Money.LIMIT) == 0, "Backup contains an inconsistent wallet balance.");
            require(lockedUntil() >= 0 && !s(settings(), "pin").isEmpty(), "Backup lacks a valid store credential.");
            JSONObject restoredSettings = settings();
            put(restoredSettings, "biometric", 0);
            saveSettings(restoredSettings);
            return null;
        });
    }
}
