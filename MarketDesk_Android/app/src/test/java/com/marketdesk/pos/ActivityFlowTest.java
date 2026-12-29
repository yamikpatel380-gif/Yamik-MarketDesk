package com.marketdesk.pos;

import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import com.google.android.material.textfield.TextInputLayout;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {24, 34}, qualifiers = "w393dp-h852dp-xxhdpi")
public class ActivityFlowTest {
    @Test public void onboardingInventoryCashCheckoutAndCameraGalleryEntryPoints() throws Exception {
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a = controller.get();
            settle(a);
            assertNotNull(findText(a, "Set up your store"));
            field(a, "Supermarket name").setText("Test Store");
            click(a, "Continue");
            field(a, "Merchant UPI ID").setText("retail@bank");
            click(a, "Continue");
            field(a, "Admin PIN").setText("1487");
            field(a, "Confirm PIN").setText("1487");
            click(a, "Open MarketDesk");
            settle(a);
            assertNotNull(findText(a, "Dashboard"));
            assertNotNull(findText(a, "No completed sales"));
            clickEntry(a, "AI Stock Forecast");
            settle(a);
            assertNotNull(findText(a, "Next 7 days"));
            assertNotNull(findText(a, "No products found"));
            a.getOnBackPressedDispatcher().onBackPressed();
            settle(a);
            click(a, "Add Product");
            assertNotNull(field(a, "Product name"));

            click(a, "Take Photo");
            Intent camera = shadowOf(a).getNextStartedActivityForResult().intent;
            assertEquals(CameraActivity.class.getName(), camera.getComponent().getClassName());
            assertFalse(camera.getBooleanExtra("scan", true));

            click(a, "Choose from Gallery");
            Intent gallery = shadowOf(a).getNextStartedActivityForResult().intent;
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, gallery.getAction());
            assertArrayEquals(new String[]{"image/*"}, gallery.getStringArrayExtra(Intent.EXTRA_MIME_TYPES));

            click(a, "Scan Barcode");
            Intent scanner = shadowOf(a).getNextStartedActivityForResult().intent;
            assertTrue(scanner.getBooleanExtra("scan", false));
            assertTrue(scanner.getBooleanExtra("sound", false));
            assertEquals(ScanFeedback.CHIME, scanner.getIntExtra("scanTone", -1));

            field(a, "Product name").setText("Test Cereal");
            field(a, "Purchase price").setText("10");
            field(a, "Selling price").setText("20");
            field(a, "Available stock").setText("6");
            field(a, "Barcode number").setText("MD-123456789012");
            click(a, "Save product");
            settle(a);
            assertTrue(a.worker.submit(() -> a.db.barcode("MD-123456789012").length() > 0).get(10, TimeUnit.SECONDS));
            a.go(2);
            settle(a);
            click(a, "Link Existing Barcode");
            String firstPackage = "https://goods.example/01/08901234567890/21/first-package";
            String secondPackage = "https://goods.example/01/08901234567890/21/second-package";
            field(a, "Barcode number").setText(firstPackage);
            click(a, "Choose Product");
            settle(a);
            clickEntry(a, "Test Cereal");
            androidx.appcompat.app.AlertDialog confirm = (androidx.appcompat.app.AlertDialog)
                    org.robolectric.shadows.ShadowDialog.getLatestDialog();
            assertNotNull(confirm);
            confirm.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
            settle(a);
            assertNotNull(findText(a, firstPackage));
            assertTrue(a.worker.submit(() -> a.db.barcode(secondPackage).length() > 0).get(10, TimeUnit.SECONDS));

            a.go(1);
            settle(a);
            click(a, "Scan Barcode");
            Intent billingScanner = shadowOf(a).getNextStartedActivityForResult().intent;
            shadowOf(a).receiveResult(billingScanner, android.app.Activity.RESULT_OK,
                    new Intent().putExtra("code", secondPackage));
            settle(a);
            click(a, "Complete Bill");
            click(a, Store.WALK_IN);
            settle(a);
            field(a, "Cash received").setText("50");
            click(a, "Complete Sale");
            settle(a);
            assertNotNull(findText(a, "Payment received"));
            assertEquals(5, (long) a.worker.submit(() -> Json.n(a.db.barcode("MD-123456789012"), "stock")).get(10, TimeUnit.SECONDS));
            a.lock();
            assertNotNull(findText(a, "Enter your admin PIN"));
        }
    }

    @Test @Config(sdk = 34) public void cardQrSelectsWalletWithoutChargingUntilCustomerPinAndConfirmation() throws Exception {
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity a = controller.get();
            settle(a);
            String customer = Store.id(), item = Store.id(), memberQr = "YMD-" + Store.id();
            a.settings = a.worker.submit(() -> {
                var store = a.db.settings();
                Json.put(store, "name", "Test Store");
                Json.put(store, "pin", Secrets.hash("1487"));
                a.db.saveSettings(store);
                a.db.productSave(Json.obj("id", item, "name", "Test wallet product", "category", "Test",
                        "barcode", "TEST-WALLET-SKU", "price", 2_000, "cost", 700, "stock", 6, "threshold", 1, "tax", 0,
                        "archived", 0, "data", "{}"), true);
                a.db.insert("customers", Json.obj("id", customer, "name", "Wallet test member", "phone", "9999999999",
                        "membership", memberQr, "joined", Dates.day(-5), "expires", Dates.day(30)));
                a.db.wallets.ensure(customer);
                a.db.wallets.setPin(customer, "672951", null);
                a.db.wallets.recharge(customer, 5_000, "Cash", "", "Test cashier", "recharge:ui");
                return store;
            }).get(20, TimeUnit.SECONDS);
            a.unlock();
            a.go(1);
            settle(a);
            click(a, "Scan Barcode");
            Intent productScanner = shadowOf(a).getNextStartedActivityForResult().intent;
            shadowOf(a).receiveResult(productScanner, android.app.Activity.RESULT_OK, new Intent().putExtra("code", "TEST-WALLET-SKU"));
            settle(a);
            click(a, "Scan Barcode");
            Intent memberScanner = shadowOf(a).getNextStartedActivityForResult().intent;
            shadowOf(a).receiveResult(memberScanner, android.app.Activity.RESULT_OK,
                    new Intent().putExtra("code", Membership.PREFIX + memberQr).putExtra("cameraScan", true));
            settle(a);
            assertNotNull(findText(a, "Wallet test member"));
            assertEquals(5_000, (long) a.worker.submit(() -> Json.n(a.db.wallets.account(customer), "balance")).get(10, TimeUnit.SECONDS));
            assertEquals(0, (long) a.worker.submit(() -> a.db.count("SELECT COUNT(*) value FROM sales")).get(10, TimeUnit.SECONDS));

            click(a, "MarketDesk Wallet");
            confirmDialog();
            settle(a);
            confirmDialog();
            var pin = (androidx.appcompat.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
            findField(pin.getWindow().getDecorView(), "Customer PIN").setText("672951");
            confirmDialog();
            settle(a);
            var cashier = (androidx.appcompat.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
            findField(cashier.getWindow().getDecorView(), "Cashier name").setText("Test cashier");
            confirmDialog();
            settle(a);
            assertEquals(3_000, (long) a.worker.submit(() -> Json.n(a.db.wallets.account(customer), "balance")).get(10, TimeUnit.SECONDS));
            assertEquals(1, (long) a.worker.submit(() -> a.db.count("SELECT COUNT(*) value FROM sales")).get(10, TimeUnit.SECONDS));
            assertNotNull(findText(a, "Wallet amount deducted"));
        }
    }

    private static void confirmDialog() {
        var dialog = (androidx.appcompat.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertNotNull(dialog);
        assertTrue(dialog.isShowing());
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static void settle(MainActivity a) throws Exception {
        for (int i = 0; i < 3; i++) {
            a.worker.submit(() -> {}).get(20, TimeUnit.SECONDS);
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    private static void click(MainActivity a, String label) {
        View button = findText(a, label);
        assertNotNull("Button " + label, button);
        assertTrue("Clickable " + label, button.performClick());
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static void clickEntry(MainActivity a, String label) {
        View entry = findText(a, label);
        assertNotNull("Entry " + label, entry);
        while (!entry.isClickable() && entry.getParent() instanceof View parent) entry = parent;
        assertTrue(entry.performClick());
    }

    private static EditText field(MainActivity a, String label) {
        return findField(a.getWindow().getDecorView(), label);
    }

    private static EditText findField(View root, String label) {
        if (root instanceof TextInputLayout input && label.contentEquals(input.getHint())) return input.getEditText();
        if (root instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            EditText result = findField(group.getChildAt(i), label);
            if (result != null) return result;
        }
        return null;
    }

    private static View findText(MainActivity a, String label) {
        return findText(a.getWindow().getDecorView(), label);
    }

    private static View findText(View root, String label) {
        if (root instanceof TextView text && label.contentEquals(text.getText())) return root;
        if (root instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            View result = findText(group.getChildAt(i), label);
            if (result != null) return result;
        }
        return null;
    }
}
