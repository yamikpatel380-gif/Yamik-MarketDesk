package com.marketdesk.pos;

import android.content.Context;
import androidx.room.Room;
import androidx.test.core.app.ApplicationProvider;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import static com.marketdesk.pos.Json.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class StoreTest {
    private MarketDb room;
    private Store store;
    private JSONObject settings;
    private JSONObject product;

    @Before public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        room = Room.inMemoryDatabaseBuilder(context, MarketDb.class).allowMainThreadQueries().build();
        store = new Store(room);
        settings = store.settings();
        put(settings, "name", "Test Store");
        put(settings, "upi", "marketdesk@bank");
        put(settings, "pin", Secrets.hash("2763"));
        store.saveSettings(settings);
        product = obj("id", Store.id(), "name", "Test Biscuits", "category", "Bakery",
                "barcode", "MD-123456789012", "cost", 1500, "price", 5000, "stock", 100,
                "threshold", 4, "tax", 0, "archived", 0,
                "data", obj("photo", "aW1hZ2U=", "unit", "each", "options", obj("loyalty", true)).toString());
        store.productSave(product, true);
    }

    @After public void tearDown() { room.close(); }

    @Test public void productFieldsAndImagesPersistAndDuplicateBarcodeIsRejected() {
        String id = s(product, "id");
        JSONObject saved = store.barcode("md-123456789012");
        assertEquals(id, s(saved, "id"));
        assertEquals("aW1hZ2U=", s(read(s(saved, "data")), "photo"));
        put(saved, "price", 4700);
        store.productSave(saved, false);
        assertEquals(4700, n(store.product(id), "price"));
        put(saved, "id", Store.id());
        assertThrows(IllegalArgumentException.class, () -> store.productSave(saved, true));
        assertThrows(IllegalArgumentException.class, () -> store.adjust(id, -101, "Invalid adjustment"));
        assertEquals(100, n(store.product(id), "stock"));
    }

    @Test public void cashCheckoutIsAtomicAndIdempotentWithHistoricalPrices() {
        JSONObject draft = draft("", 2);
        Store.Quote quote = store.quote(draft, settings);
        String id = s(product, "id");
        assertThrows(IllegalArgumentException.class, () -> store.complete(draft, quote, "Cash", 9_999, "", "", 0, ""));
        assertEquals(100, n(store.product(id), "stock"));
        assertEquals(0, store.count("SELECT COUNT(*) value FROM sales"));
        Store.Completion sale = store.complete(draft, quote, "Cash", 50_000, "", "", 0, "");
        assertEquals(sale.id(), store.complete(draft, quote, "Cash", 50_000, "", "", 0, "").id());
        assertEquals(98, n(store.product(id), "stock"));
        assertEquals(1, store.count("SELECT COUNT(*) value FROM sales"));
        assertEquals(40_000, n(store.one("SELECT * FROM payments WHERE sale=?", sale.id()), "change_due"));
        assertEquals(1, store.count("SELECT COUNT(*) value FROM receipts"));
        store.update("products", id, obj("price", 9000, "name", "New Name"));
        JSONObject line = store.one("SELECT * FROM items WHERE sale=?", sale.id());
        assertEquals(5000, n(line, "price"));
        assertEquals("Test Biscuits", s(line, "name"));
    }

    @Test public void membershipAndProfileSurviveBackupAndInvoiceKeepsOriginalPoints() {
        String id = Store.id();
        store.insert("customers", obj("id", id, "name", "Test member", "phone", "+91 (98765) 43210",
                "membership", "YMD-ORIGINAL", "level", "Silver", "joined", Dates.day(-1),
                "expires", Dates.day(365), "email", "member@example.test"));
        assertEquals(id, s(store.customerByMobile("919876543210"), "id"));
        JSONObject order = draft(id, 1);
        Store.Completion sale = store.complete(order, store.quote(order, settings), "Cash", 5000, "", "", 0, "");
        JSONObject backup = store.backup();
        store.restore(backup);
        JSONObject member = store.customer(id);
        assertEquals("member@example.test", s(member, "email"));
        assertEquals(1, store.membershipPoints(member));
        store.refund(sale.id(), "Test refund");
        assertEquals(0, store.membershipPoints(member));
        JSONObject receipt = read(s(store.one("SELECT data FROM receipts WHERE sale=?", sale.id()), "data"));
        assertEquals("YMD-ORIGINAL", s(receipt, "membership"));
        assertEquals(1, n(receipt, "loyaltyPoints"));
    }

    @Test public void upiQuoteAndQrCanBeCreatedBeforePaymentWithoutRecordingASale() throws Exception {
        JSONObject draft = draft("", 1);
        Store.Quote quote = store.quote(draft, settings);
        String uri = Codes.upi("marketdesk@bank", "Test Store", quote.total(), "MDTEST");
        assertEquals("50.00", android.net.Uri.parse(uri).getQueryParameter("am"));
        assertEquals("INR", android.net.Uri.parse(uri).getQueryParameter("cu"));
        assertEquals(0, store.count("SELECT COUNT(*) value FROM sales"));
        Store.Completion paid = store.complete(draft, quote, "UPI", 0, "", "", 0, "MDTEST");
        assertEquals("MDTEST", s(store.one("SELECT reference FROM payments WHERE sale=?", paid.id()), "reference"));
    }

    @Test public void loyaltyIssuesOnceAndSplitPaymentRefundRestoresCreditAndInventory() {
        String customer = Store.id();
        store.insert("customers", obj("id", customer, "name", "Customer", "phone", ""));
        String code = "";
        for (int i = 0; i < 15; i++) {
            JSONObject draft = draft(customer, 1);
            Store.Quote quote = store.quote(draft, settings);
            assertEquals(i >= 10 ? 250 : 0, quote.loyalty());
            var result = store.complete(draft, quote, "Cash", 5000, "", "", 0, "");
            if (i == 14) code = result.issuedCode();
            else assertTrue(result.issuedCode().isEmpty());
        }
        JSONObject card = store.customerCard(customer);
        assertEquals(20_000, n(card, "balance"));
        String number = s(card, "number");
        assertEquals(10, number.length());
        assertEquals(6, code.length());
        JSONObject draft = draft(customer, 6);
        Store.Quote quote = store.quote(draft, settings);
        String secret = code;
        assertThrows(IllegalArgumentException.class, () -> store.complete(draft, quote, "Cash", 10_000, number, secret, 20_001, ""));
        Store.Completion split = store.complete(draft, quote, "Cash", 20_000, number, code, 12_000, "");
        assertEquals(3_500, n(store.one("SELECT change_due FROM payments WHERE sale=? AND method='Cash'", split.id()), "change_due"));
        assertEquals(2, store.count("SELECT COUNT(*) value FROM payments WHERE sale=?", split.id()));
        assertEquals(8_000, n(store.customerCard(customer), "balance"));
        assertEquals(16, store.purchases(customer));
        store.refund(split.id(), "Returned");
        assertEquals(20_000, n(store.customerCard(customer), "balance"));
        assertEquals(15, store.purchases(customer));
        assertEquals(85, n(store.product(s(product, "id")), "stock"));
        assertThrows(IllegalArgumentException.class, () -> store.refund(split.id(), "Duplicate"));
        assertEquals(3, store.count("SELECT COUNT(*) value FROM rewards"));
        assertEquals(1, store.count("SELECT COUNT(*) value FROM cards"));
    }

    @Test public void refundOfFirstSaleRemovesLoyaltyEligibility() {
        String customer = Store.id();
        store.insert("customers", obj("id", customer, "name", "Customer", "phone", ""));
        JSONObject first = draft(customer, 1);
        String id = store.complete(first, store.quote(first, settings), "Cash", 5000, "", "", 0, "").id();
        store.refund(id, "Return");
        assertEquals(0, store.purchases(customer));
        assertEquals(100, n(store.product(s(product, "id")), "stock"));
    }

    @Test public void encryptedBackupRestoresDataAndRejectsWrongPasswordOrMissingTable() throws Exception {
        JSONObject draft = draft("", 1);
        Store.Completion sale = store.complete(draft, store.quote(draft, settings), "Cash", 5000, "", "", 0, "");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Interchange.backup(out, store.backup(), "marketdesk test passphrase");
        byte[] bytes = out.toByteArray();
        assertThrows(Exception.class, () -> Interchange.restore(new ByteArrayInputStream(bytes), "wrong password"));
        JSONObject restore = Interchange.restore(new ByteArrayInputStream(bytes), "marketdesk test passphrase");
        store.update("products", s(product, "id"), obj("stock", 3, "name", "Changed"));
        assertThrows(IllegalArgumentException.class, () -> store.restore(obj("format", 1)));
        assertEquals(3, n(store.product(s(product, "id")), "stock"));
        store.restore(restore);
        assertEquals(99, n(store.product(s(product, "id")), "stock"));
        assertEquals("Test Biscuits", s(store.product(s(product, "id")), "name"));
        assertEquals(sale.number(), s(store.one("SELECT number FROM sales WHERE id=?", sale.id()), "number"));
        assertTrue(store.authenticate("2763"));
    }

    @Test public void pinFailuresPersistAndDelayRetries() {
        for (int i = 0; i < 5; i++) assertFalse(store.authenticate("1111"));
        assertTrue(store.lockedUntil() > Store.now());
        assertFalse(store.authenticate("2763"));
    }

    @Test public void sqliteHistoryPersistsAcrossDatabaseReopen() {
        Context context = ApplicationProvider.getApplicationContext();
        String name = Store.id() + ".db";
        String id = Store.id();
        MarketDb first = MarketDb.open(context, name);
        try {
            Store disk = new Store(first);
            disk.restore(store.backup());
            JSONObject draft = draft("", 1);
            put(draft, "id", id);
            disk.complete(draft, disk.quote(draft, settings), "Cash", 5000, "", "", 0, "");
        } finally { first.close(); }
        MarketDb next = MarketDb.open(context, name);
        try {
            Store disk = new Store(next);
            assertEquals(id, s(disk.one("SELECT id FROM sales WHERE id=?", id), "id"));
            assertEquals(99, n(disk.product(s(product, "id")), "stock"));
        } finally { next.close(); context.deleteDatabase(name); }
    }

    @Test public void forecastHistoryUsesCompletedNonRefundedDaysAndActiveProducts() {
        long[] days = {Dates.day(-3), Dates.day(-2), Dates.day(-1), Dates.day(0)};
        JSONObject twoUnits = draft("", 2);
        var paid = store.complete(twoUnits, store.quote(twoUnits, settings), "Cash", 10_000, "", "", 0, "");
        store.update("sales", paid.id(), obj("time", days[1]));
        JSONObject threeUnits = draft("", 3);
        var refunded = store.complete(threeUnits, store.quote(threeUnits, settings), "Cash", 15_000, "", "", 0, "");
        store.update("sales", refunded.id(), obj("time", days[1] + 50));
        store.refund(refunded.id(), "Test refund");
        JSONObject today = draft("", 1);
        store.complete(today, store.quote(today, settings), "Cash", 5000, "", "", 0, "");

        var history = store.dailyProductSales(days);
        assertEquals(1, history.size());
        assertEquals(s(product, "id"), s(history.get(0), "product"));
        assertEquals(1, n(history.get(0), "day_index"));
        assertEquals(2, n(history.get(0), "units"));
        store.update("products", s(product, "id"), obj("archived", 1));
        assertTrue(store.dailyProductSales(days).isEmpty());
    }

    @Test public void linksPackageCodesToTheSameProductAndPromotesAfterRemoval() {
        String id = s(product, "id");
        assertTrue(store.linkBarcode(id, " 036000291452 "));
        assertFalse(store.linkBarcode(id, "0036000291452"));
        assertEquals(id, s(store.barcode("0036000291452"), "id"));
        assertEquals(id, s(store.barcode("MD-123456789012"), "id"));
        JSONObject other = read(product.toString());
        String otherId = Store.id();
        put(other, "id", otherId);
        put(other, "barcode", null);
        store.productSave(other, true);
        assertThrows(IllegalArgumentException.class, () -> store.linkBarcode(otherId, "0036000291452"));
        assertTrue(store.linkBarcode(otherId, "ALT-0006"));
        assertEquals("ALT-0006", s(store.product(otherId), "barcode"));
        put(other, "barcode", "036000291452");
        assertThrows(IllegalArgumentException.class, () -> store.productSave(other, false));
        store.removeBarcode(id, "MD-123456789012");
        assertEquals("036000291452", s(store.product(id), "barcode"));
        assertTrue(store.alternateBarcodes(id).isEmpty());
        assertEquals(0, store.barcode("MD-123456789012").length());
        store.update("products", id, obj("archived", 1));
        assertEquals(0, store.barcode("036000291452").length());
        assertThrows(IllegalArgumentException.class, () -> store.linkBarcode(otherId, "036000291452"));
    }

    @Test public void backupPreservesAliasesAndCanRestoreAnOlderBackup() {
        String id = s(product, "id");
        assertTrue(store.linkBarcode(id, "8901234567890"));
        JSONObject modern = store.backup();
        store.removeBarcode(id, "8901234567890");
        store.restore(modern);
        assertEquals(id, s(store.barcode("8901234567890"), "id"));
        JSONObject legacy = read(modern.toString());
        put(legacy, "format", 1);
        legacy.remove("alternate_barcodes");
        store.restore(legacy);
        assertTrue(store.alternateBarcodes(id).isEmpty());
        assertEquals(id, s(store.barcode("MD-123456789012"), "id"));
    }

    @Test public void upgradeFromRoomVersionOnePreservesInventoryAndSales() throws Exception {
        String productId = s(product, "id");
        JSONObject draft = draft("", 2);
        String paid = store.complete(draft, store.quote(draft, settings), "Cash", 10_000, "", "", 0, "").id();
        JSONObject snapshot = store.backup();
        Context context = ApplicationProvider.getApplicationContext();
        String name = Store.id() + ".db";
        writeLegacy(context, name, snapshot, 1);

        MarketDb upgraded = MarketDb.open(context, name);
        try {
            Store migrated = new Store(upgraded);
            assertEquals(98, n(migrated.barcode("MD-123456789012"), "stock"));
            assertEquals(paid, s(migrated.one("SELECT id FROM sales WHERE id=?", paid), "id"));
            assertEquals("Test Store", s(migrated.settings(), "name"));
            assertTrue(migrated.linkBarcode(productId, "ALT-001"));
            assertEquals(productId, s(migrated.barcode("ALT-001"), "id"));
        } finally { upgraded.close(); context.deleteDatabase(name); }
    }

    @Test public void crmLinksLeadsDealsAndTasksAndReportsFromSavedRecords() {
        CrmStore crm = new CrmStore(store);
        String person = Store.id(), deal = Store.id(), task = Store.id();
        crm.savePerson(obj("id", person, "kind", 0, "name", "Avery", "company", "Pantry",
                "email", "", "phone", "", "owner", "Mira", "source", "Referral", "status", "New",
                "notes", "", "updated", Store.now()), true);
        crm.saveDeal(obj("id", deal, "title", "Pantry rollout", "person", person, "owner", "Mira", "amount", 29_000,
                "currency", "INR", "stage", "Proposal", "close_date", 0, "notes", "", "updated", Store.now()), true);
        crm.saveTask(obj("id", task, "title", "Follow up", "deal", deal, "owner", "Mira",
                "due", Dates.day(-1), "completed", 0, "notes", "", "updated", Store.now()), true);
        assertEquals(1, crm.overview().open());
        assertEquals(1, crm.overview().overdue());
        assertEquals(1, crm.overview().leads());
        assertEquals("Avery", s(crm.deals("Pantry", "Proposal", 10).get(0), "person_name"));
        assertEquals(29_000, n(crm.pipeline("Mira", 0).get(0), "value"));
        crm.convertLead(person);
        crm.moveDeal(deal, "Won");
        crm.completeTask(task, true);
        assertTrue(crm.people(false, "", 10).isEmpty());
        assertEquals(person, s(crm.people(true, "Avery", 10).get(0), "id"));
        assertEquals("Won", s(crm.pipeline("Mira", 0).get(0), "stage"));
        assertEquals(0, crm.overview().overdue());
        store.restore(store.backup());
        assertEquals(deal, s(crm.tasks("", 1, 10).get(0), "deal"));
    }

    @Test public void longPackageQrAddedWithProductCanBeUsedWhenBilling() {
        String id = s(product, "id");
        String code = "https://labels.example/manufacturer/warehouse/package-catalogue/batch-overview?product=copy-with-more-than-eighty-characters";
        put(product, "barcode", code);
        store.productSave(product, false);
        assertEquals(id, s(store.barcode(code), "id"));
        assertEquals(id, s(store.barcode("  \uFEFF" + code + "  "), "id"));
        assertTrue(store.barcode(code + "&differentNumber=2000").length() == 0);
    }

    @Test public void serializedGs1QrMatchesTheSameProductAndPrintedCode() {
        String id = s(product, "id");
        String first = "https://goods.example/01/08901234567890/21/item-1001";
        String second = "https://goods.example/01/08901234567890/21/item-1002";
        assertTrue(store.linkBarcode(id, first));
        assertEquals(id, s(store.barcode(second), "id"));
        assertEquals(id, s(store.barcode("8901234567890"), "id"));
        assertEquals(id, s(store.barcode("(01)08901234567890(21)item-1003"), "id"));
        assertEquals(0, store.barcode("https://goods.example/01/08901234567891/21/wrong-check-digit").length());
        assertFalse(store.linkBarcode(id, second));
    }

    @Test public void walletSaleDeductionInvoiceStockAndRefundAreAtomicAndIdempotent() {
        String customer = walletMember(Dates.day(90));
        assertEquals(0, n(store.wallets.account(customer), "balance"));
        store.wallets.recharge(customer, 12_500, "Cash", "", "Owner", "recharge:test");
        store.wallets.recharge(customer, 12_500, "Cash", "", "Owner", "recharge:test");
        String productId = s(product, "id");
        JSONObject order = draft(customer, 2);
        Store.Quote review = store.quote(order, settings);
        assertEquals(12_500, n(store.wallets.account(customer), "balance"));
        assertThrows(IllegalArgumentException.class, () -> store.wallets.authorize(customer, "000000"));
        var permit = store.wallets.authorize(customer, "672951");
        var pay = new WalletStore.Plan(10_000, permit, "Cashier", "");
        Store.Completion paid = store.complete(order, review, WalletStore.METHOD, 0, "", "", 0, "", pay);
        assertEquals(paid.id(), store.complete(order, review, WalletStore.METHOD, 0, "", "", 0, "", pay).id());
        assertEquals(98, n(store.product(productId), "stock"));
        assertEquals(2_500, n(store.wallets.account(customer), "balance"));
        assertEquals(1, store.count("SELECT COUNT(*) value FROM sales"));
        assertEquals(1, store.wallets.history(customer, "Purchase", paid.number(), 10).size());
        JSONObject receipt = read(s(store.one("SELECT data FROM receipts WHERE sale=?", paid.id()), "data"));
        assertEquals(12_500, n(child(receipt, "wallet"), "before_balance"));
        assertEquals(2_500, n(child(receipt, "wallet"), "after_balance"));
        assertTrue(s(receipt, "membership").startsWith("•••• "));
        store.wallets.freeze(customer, true);
        store.refund(paid.id(), "Return", "Refund cashier");
        assertEquals(100, n(store.product(productId), "stock"));
        assertEquals(12_500, n(store.wallets.account(customer), "balance"));
        assertEquals("Refund cashier", s(store.wallets.history(customer, "Refund", "", 10).get(0), "cashier"));
        assertThrows(IllegalArgumentException.class, () -> store.refund(paid.id(), "Duplicate"));
    }

    @Test public void failedAndSplitPaymentsRejectInvalidBalancesAndDuplicateReferences() {
        String customer = walletMember(Dates.day(90));
        store.wallets.recharge(customer, 2_000, "UPI", "UTR123456", "Cashier", "upi:one");
        assertThrows(IllegalArgumentException.class, () ->
                store.wallets.recharge(customer, 3_000, "UPI", "utr-123456", "Cashier", "upi:duplicate"));
        JSONObject order = draft(customer, 1);
        var review = store.quote(order, settings);
        var permit = store.wallets.authorize(customer, "672951");
        assertThrows(IllegalArgumentException.class, () -> store.complete(order, review, WalletStore.METHOD,
                0, "", "", 0, "", new WalletStore.Plan(5_000, permit, "Owner", "")));
        assertThrows(IllegalArgumentException.class, () -> store.complete(order, review, "UPI",
                0, "", "", 0, "UTR123456", new WalletStore.Plan(1_200, permit, "Owner", "UTR123456")));
        assertEquals(2_000, n(store.wallets.account(customer), "balance"));
        assertEquals(100, n(store.product(s(product, "id")), "stock"));
        assertEquals(0, store.count("SELECT COUNT(*) value FROM sales"));
        assertEquals(0, store.count("SELECT COUNT(*) value FROM payments"));
        assertEquals(0, store.count("SELECT COUNT(*) value FROM receipts"));
        var paid = store.complete(order, review, "UPI", 0, "", "", 0, "UTR987654",
                new WalletStore.Plan(1_200, permit, "Owner", "UTR987654"));
        assertEquals(800, n(store.wallets.account(customer), "balance"));
        assertEquals(5_000, store.count("SELECT SUM(amount) value FROM payments WHERE sale=?", paid.id()));
    }

    @Test public void renewalPreservesExistingQrAndCanSpendExpiredWalletWithoutLosingBalance() {
        String customer = walletMember(Dates.day(-2));
        String qr = s(store.customer(customer), "membership");
        String number = s(store.wallets.account(customer), "number");
        assertTrue(number.matches("[0-9]{16}"));
        put(settings, "renewal2", 1_250);
        store.saveSettings(settings);
        store.wallets.recharge(customer, 3_000, "Card", "TERM12345", "Owner", "card:test");
        JSONObject order = draft(customer, 1);
        var review = store.quote(order, settings);
        var permit = store.wallets.authorize(customer, "672951");
        assertThrows(IllegalArgumentException.class, () -> store.complete(order, review, WalletStore.METHOD, 0, "", "", 0, "",
                new WalletStore.Plan(5_000, permit, "Owner", "")));
        var quote = store.wallets.quoteRenewal(customer, 2);
        assertEquals(1_250, quote.price());
        store.wallets.renew(customer, quote, WalletStore.METHOD, "", "Owner", permit, "renew:test");
        store.wallets.renew(customer, quote, WalletStore.METHOD, "", "Owner", permit, "renew:test");
        assertEquals(1_750, n(store.wallets.account(customer), "balance"));
        assertEquals(qr, s(store.customer(customer), "membership"));
        assertEquals(number, s(store.wallets.account(customer), "number"));
        assertEquals(quote.newExpiry(), n(store.customer(customer), "expires"));
        var lifetime = store.wallets.quoteRenewal(customer, 4);
        store.wallets.renew(customer, lifetime, "No charge", "", "Owner", null, "renew:lifetime");
        assertEquals(WalletStore.LIFETIME, n(store.customer(customer), "expires"));
        assertEquals(1_750, n(store.wallets.account(customer), "balance"));
    }

    @Test public void walletLedgerPersistsAcrossCloseReopenAndRejectsStaleRestore() {
        Context context = ApplicationProvider.getApplicationContext();
        String name = Store.id() + ".db";
        String customer = walletMember(Dates.day(90));
        JSONObject before = store.backup();
        store.wallets.recharge(customer, 9_050, "Cash", "", "Owner", "recharge:persist");
        JSONObject after = store.backup();
        try {
            MarketDb first = MarketDb.open(context, name);
            try { new Store(first).restore(after); } finally { first.close(); }
            MarketDb second = MarketDb.open(context, name);
            try {
                Store disk = new Store(second);
                assertEquals(9_050, n(disk.wallets.account(customer), "balance"));
                assertEquals(1, disk.wallets.history(customer, "Recharge", "persist", 20).size());
                assertThrows(IllegalArgumentException.class, () -> disk.restore(before));
                assertEquals(9_050, n(disk.wallets.account(customer), "balance"));
                disk.restore(after);
                assertNotNull(disk.wallets.authorize(customer, "672951"));
            } finally { second.close(); }
        } finally { context.deleteDatabase(name); }
    }

    @Test public void migrationFromVersionFourKeepsMembershipQrAndStartsWalletAtZero() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        String name = Store.id() + ".db";
        String customer = walletMember(Dates.day(30));
        String existingQr = s(store.customer(customer), "membership");
        var order = draft(customer, 1);
        var paid = store.complete(order, store.quote(order, settings), "Cash", 5_000, "", "", 0, "");
        try {
            writeLegacy(context, name, store.backup(), 4);
            MarketDb upgraded = MarketDb.open(context, name);
            try {
                Store migrated = new Store(upgraded);
                assertEquals(existingQr, s(migrated.customer(customer), "membership"));
                assertEquals(99, n(migrated.product(s(product, "id")), "stock"));
                assertEquals(paid.id(), s(migrated.one("SELECT id FROM sales WHERE id=?", paid.id()), "id"));
                assertEquals(0, n(migrated.wallets.ensure(customer), "balance"));
            } finally { upgraded.close(); }
        } finally { context.deleteDatabase(name); }
    }

    private void writeLegacy(Context context, String name, JSONObject snapshot, int version) throws Exception {
        android.database.sqlite.SQLiteDatabase old = context.openOrCreateDatabase(name, 0, null);
        try (var input = getClass().getResourceAsStream("/com.marketdesk.pos.MarketDb/" + version + ".json")) {
            assertNotNull(input);
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int size;
            while ((size = input.read(buffer)) != -1) bytes.write(buffer, 0, size);
            JSONObject schema = child(read(bytes.toString("UTF-8")), "database");
            for (JSONObject entity : rows(array(schema, "entities"))) {
                String table = s(entity, "tableName");
                old.execSQL(s(entity, "createSql").replace("${TABLE_NAME}", table));
                for (JSONObject index : rows(array(entity, "indices")))
                    old.execSQL(s(index, "createSql").replace("${TABLE_NAME}", table));
                for (JSONObject row : rows(array(snapshot, table))) {
                    android.content.ContentValues values = new android.content.ContentValues();
                    for (var keys = row.keys(); keys.hasNext();) {
                        String key = keys.next();
                        if (row.isNull(key)) values.putNull(key);
                        else if (row.opt(key) instanceof Number number) values.put(key, number.longValue());
                        else values.put(key, s(row, key));
                    }
                    old.insertOrThrow(table, null, values);
                }
            }
            org.json.JSONArray setup = array(schema, "setupQueries");
            for (int i = 0; i < setup.length(); i++) old.execSQL(setup.getString(i));
            old.setVersion(version);
        } finally { old.close(); }

    }

    private String walletMember(long expires) {
        String customer = Store.id();
        store.insert("customers", obj("id", customer, "name", "Wallet member", "phone", "9876543210",
                "membership", "YMD-" + Store.id(), "joined", Dates.day(-20), "expires", expires));
        store.wallets.ensure(customer);
        store.wallets.setPin(customer, "672951", null);
        return customer;
    }

    private JSONObject draft(String customer, int quantity) {
        return obj("id", Store.id(), "customer", customer,
                "cart", obj(s(product, "id"), obj("quantity", quantity, "discount", 0)));
    }
}
