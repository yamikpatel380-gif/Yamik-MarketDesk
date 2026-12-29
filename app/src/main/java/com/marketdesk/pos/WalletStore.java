package com.marketdesk.pos;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;
import static com.marketdesk.pos.Json.*;

final class WalletStore {
    static final String METHOD = "MarketDesk Wallet";
    static final long LIFETIME = Long.MAX_VALUE;
    static final String[] TERMS = {"1 Month", "3 Months", "6 Months", "1 Year", "Lifetime Membership"};
    private static final int[] MONTHS = {1, 3, 6, 12};
    private final Store db;

    WalletStore(Store db) { this.db = db; }

    record Permit(String customer, String credential, long until) {}
    record Plan(long amount, Permit permit, String cashier, String reference) {}
    record Renewal(int term, long oldExpiry, long newExpiry, long price) {}

    JSONObject account(String id) { return db.one("SELECT * FROM wallet_accounts WHERE id=?", id); }

    JSONObject ensure(String id) {
        return db.transaction(() -> {
            JSONObject account = account(id);
            if (account.length() > 0) return account;
            require(!s(db.customer(id), "membership").isEmpty(), "Create a Customer Card first.");
            String number;
            do {
                number = String.format(Locale.ROOT, "9%015d",
                        Math.floorMod(Secrets.RANDOM.nextLong(), 1_000_000_000_000_000L));
            } while (db.count("SELECT COUNT(*) value FROM wallet_accounts WHERE number=?", number) != 0);
            db.insert("wallet_accounts", obj("id", id, "number", number, "pin", "", "balance", 0,
                    "frozen", 0, "failures", 0, "locked", 0));
            return account(id);
        });
    }

    void setPin(String id, String pin, Permit previous) {
        require(pin.matches("[0-9]{6,8}") && !pin.matches("([0-9])\\1{5,7}"), "Choose a 6–8 digit customer PIN.");
        db.transaction(() -> {
            JSONObject account = account(id);
            require(account.length() > 0, "Open the Customer Card first.");
            if (!s(account, "pin").isEmpty()) requirePermit(account, previous);
            db.update("wallet_accounts", id, obj("pin", Secrets.hash(pin), "failures", 0, "locked", 0));
            return true;
        });
    }

    Permit authorize(String id, String pin) {
        if (!pin.matches("[0-9]{6,8}")) throw new IllegalArgumentException("Enter the 6–8 digit customer PIN.");
        Permit permit = db.transaction(() -> {
            JSONObject account = account(id);
            require(!s(account, "pin").isEmpty(), "Set a customer PIN on the Customer Card first.");
            require(n(account, "locked") <= Store.now(), "Customer PIN is temporarily locked. Try again later.");
            if (Secrets.matches(pin, s(account, "pin"))) {
                db.update("wallet_accounts", id, obj("failures", 0, "locked", 0));
                return new Permit(id, s(account, "pin"), Store.now() + 180_000);
            }
            long failures = n(account, "failures") + 1;
            long wait = failures < 5 ? 0 : Math.min(900_000, 30_000 * (1L << (int) Math.min(5, failures - 5)));
            db.update("wallet_accounts", id, obj("failures", failures, "locked", Store.now() + wait));
            return null;
        });
        require(permit != null, "Customer PIN did not match.");
        return permit;
    }

    void freeze(String id, boolean frozen) {
        db.transaction(() -> {
            require(account(id).length() > 0, "Wallet unavailable.");
            db.update("wallet_accounts", id, obj("frozen", frozen ? 1 : 0));
            return true;
        });
    }

    static boolean usable(JSONObject customer, JSONObject wallet) {
        return customer.length() > 0 && n(customer, "expires") > Store.now()
                && wallet.length() > 0 && n(wallet, "frozen") == 0;
    }

    static String status(JSONObject customer, JSONObject wallet) {
        if (n(wallet, "frozen") != 0) return "Frozen";
        return n(customer, "expires") > Store.now() ? "Active" : "Expired";
    }

    static String expiry(long time) {
        return time == LIFETIME ? "Lifetime" : Dates.format(time, "dd MMM yyyy");
    }

    static String masked(String number) {
        return number.length() < 4 ? "—" : "•••• " + number.substring(number.length() - 4);
    }

    void recharge(String id, long amount, String method, String reference, String cashier, String operation) {
        require(amount > 0 && amount <= Money.LIMIT, "Enter a positive recharge amount.");
        require(external(method), "Choose a verified recharge method.");
        db.transaction(() -> {
            if (existing(operation)) return true;
            JSONObject wallet = account(id);
            require(wallet.length() > 0 && n(wallet, "frozen") == 0, "Unfreeze the wallet before adding balance.");
            require(!s(wallet, "pin").isEmpty(), "Set a customer PIN before adding balance.");
            record(operation, wallet, "Recharge", amount, amount, method, reference, "", cashier, 0, 0);
            return true;
        });
    }

    Renewal quoteRenewal(String id, int term) {
        JSONObject customer = db.customer(id);
        require(!s(customer, "membership").isEmpty() && term >= 0 && term < TERMS.length, "Choose a renewal period.");
        long old = n(customer, "expires");
        require(old != LIFETIME, "This card already has lifetime membership.");
        long next = term == MONTHS.length ? LIFETIME : Instant.ofEpochMilli(Math.max(Store.now(), old))
                .atZone(ZoneId.systemDefault()).plusMonths(MONTHS[term]).toInstant().toEpochMilli();
        return new Renewal(term, old, next, n(db.settings(), "renewal" + term));
    }

    void renew(String id, Renewal reviewed, String method, String reference, String cashier, Permit permit, String operation) {
        db.transaction(() -> {
            if (existing(operation)) return true;
            Renewal current = quoteRenewal(id, reviewed.term());
            require(current.oldExpiry() == reviewed.oldExpiry() && current.price() == reviewed.price(), "Renewal changed. Review the new quote.");
            JSONObject wallet = account(id);
            require(wallet.length() > 0, "Wallet unavailable.");
            require(reviewed.price() == 0 || METHOD.equals(method) || external(method), "Choose a verified renewal payment.");
            long debit = 0;
            if (reviewed.price() > 0 && METHOD.equals(method)) {
                requirePermit(wallet, permit);
                require(n(wallet, "frozen") == 0, "Unfreeze the wallet before paying.");
                debit = reviewed.price();
            }
            record(operation, wallet, "Renewal", reviewed.price(), -debit,
                    reviewed.price() == 0 ? "No charge" : method, reference, "", cashier,
                    reviewed.oldExpiry(), reviewed.newExpiry());
            db.update("customers", id, obj("expires", reviewed.newExpiry()));
            return true;
        });
    }

    JSONObject purchase(String id, Plan plan, String invoice, String sale, String external) {
        JSONObject wallet = account(id);
        require(usable(db.customer(id), wallet), "Customer Card is expired, frozen or unavailable.");
        requirePermit(wallet, plan.permit());
        require(plan.amount() > 0, "Enter a positive wallet payment.");
        return record("purchase:" + sale, wallet, "Purchase", plan.amount(), -plan.amount(),
                external, plan.reference(), invoice, plan.cashier(), 0, 0);
    }

    void reverse(JSONObject sale, String cashier) {
        String id = s(sale, "id");
        JSONObject original = db.one("SELECT * FROM wallet_entries WHERE id=?", "purchase:" + id);
        if (original.length() == 0) return;
        long amount = n(original, "amount");
        record("refund:" + id, account(s(original, "wallet")), "Refund", amount, amount,
                METHOD, s(original, "id"), s(sale, "number"), cashier, 0, 0);
    }

    List<JSONObject> history(String id, String type, String search, int limit) {
        return db.query("SELECT * FROM wallet_entries WHERE wallet=? AND (?='' OR kind=?) "
                + "AND instr(lower(id||' '||name||' '||invoice||' '||reference||' '||cashier),lower(?))>0 "
                + "ORDER BY rowid DESC LIMIT ?", id, type, type, search, limit);
    }

    private static boolean external(String method) {
        return "Cash".equals(method) || "UPI".equals(method) || "Card".equals(method);
    }

    private boolean existing(String id) {
        return db.count("SELECT COUNT(*) value FROM wallet_entries WHERE id=?", id) != 0;
    }

    private JSONObject record(String operation, JSONObject wallet, String kind, long amount, long delta,
                              String method, String reference, String invoice, String cashier, long oldExpiry, long newExpiry) {
        String id = s(wallet, "id");
        require(!id.isEmpty(), "Wallet unavailable.");
        require(!cashier.trim().isEmpty() && cashier.trim().length() <= 80, "Enter the cashier name.");
        long before = n(wallet, "balance"), after = Math.addExact(before, delta);
        require(after >= 0, "Insufficient wallet balance.");
        require(after <= Money.LIMIT, "Wallet balance exceeds the supported limit.");
        String checked = reference == null ? "" : reference.trim();
        String verification = null;
        if ("UPI".equals(method) || "Card".equals(method)) {
            require(checked.matches("[A-Za-z0-9/-]{6,64}"), "Enter the reference from the approved external payment.");
            verification = method + ":" + checked.replace("-", "").replace("/", "").toUpperCase(Locale.ROOT);
            require(db.count("SELECT COUNT(*) value FROM wallet_entries WHERE verification=?", verification) == 0,
                    "This external payment reference was already used.");
        } else require("Cash".equals(method) || METHOD.equals(method) || "No charge".equals(method), "Choose a payment method.");
        JSONObject entry = obj("id", operation, "wallet", id, "kind", kind, "time", Store.now(),
                "name", s(db.customer(id), "name"), "cashier", cashier.trim(), "method", method,
                "reference", checked, "invoice", invoice, "status", "Completed", "amount", amount,
                "before_balance", before, "after_balance", after, "verification", verification,
                "old_expiry", oldExpiry, "new_expiry", newExpiry);
        db.insert("wallet_entries", entry);
        db.update("wallet_accounts", id, obj("balance", after));
        return entry;
    }

    private static void requirePermit(JSONObject wallet, Permit permit) {
        require(permit != null && permit.until() > Store.now() && s(wallet, "id").equals(permit.customer())
                && n(wallet, "locked") <= Store.now() && !s(wallet, "pin").isEmpty() && s(wallet, "pin").equals(permit.credential()), "Authorize with the customer PIN again.");
    }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new IllegalArgumentException(reason);
    }
}
