package com.marketdesk.pos;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import androidx.test.core.app.ApplicationProvider;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static com.marketdesk.pos.Json.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ArtworkTest {
    @Test public void barcodeLabelDecodesAndRendersTextUnderBars() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        String value = "MD-959302491843";
        File file = Artwork.labels(context, "MARKETDESK", value, "Chocolate Biscuit", "₹20.00", BarcodeFormat.CODE_128, 1);
        Bitmap image = BitmapFactory.decodeFile(file.getAbsolutePath());
        assertEquals(1080, image.getWidth());
        assertEquals(value, decode(image));
        boolean visible = false;
        for (int y = 370; y < 409; y++) for (int x = 66; x < 460; x++)
            if (image.getPixel(x, y) == android.graphics.Color.BLACK) visible = true;
        assertTrue("The number should be printed below the bars", visible);
    }

    @Test public void renderedCustomerCardHasScannableMembershipNumber() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        String number = "YMD-CUSTOMER-CARD";
        long today = Dates.day(0);
        File card = Artwork.membership(context, obj("membership", number, "name", "Test Member",
                "phone", "1234567890", "level", "Silver", "joined", today, "expires", Dates.day(365)), 4);
        Bitmap image = BitmapFactory.decodeFile(card.getAbsolutePath());
        try {
            assertEquals("MARKETDESK:MEMBER:" + number, decode(image));
        } finally { image.recycle(); }
    }

    @Test public void premiumWalletCardBackKeepsLegacyQrSeparateFromBalanceAndNumber() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        String token = "YMD-7B9BB69365444939B71489B3471639A4";
        var art = Artwork.walletCard(context, obj("membership", token, "name", "Test Member",
                "level", "Silver", "joined", Dates.day(0), "expires", Dates.day(30)),
                obj("number", "9000001234567890", "balance", 9540), 7);
        Bitmap front = Artwork.preview(art.front());
        Bitmap back = Artwork.preview(art.back());
        try {
            assertTrue(front.getWidth() > front.getHeight());
            assertEquals(front.getHeight(), back.getHeight());
            assertEquals(Membership.PREFIX + token, decode(back));
            assertTrue(art.both().length() > 0);
        } finally { front.recycle(); back.recycle(); }
    }

    @Test public void upiQrDecodesExactOfflinePayload() throws Exception {
        String payload = Codes.upi("store@bank", "Market Desk", 12345, "MDunique");
        assertEquals(payload, decode(Codes.qr(payload, 648)));
    }

    @Test public void longReceiptRendersFiveTemplatesIncludingHistoricalItemsAndFooter() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        List<JSONObject> rows = new ArrayList<>();
        for (int i = 0; i < 75; i++) rows.add(obj("name", "Product " + i + " with a long item description that wraps to more than one line",
                "quantity", 2, "price", 9000, "discount", 0, "loyalty", 0, "tax", 0, "total", 18_000));
        JSONObject sale = obj("id", Store.id(), "number", "MD-TEST-LONG", "name", "Test customer", "phone", "", "time", Store.now(),
                "currency", "INR", "subtotal", 1_350_000, "total", 1_350_000);
        List<JSONObject> payments = Arrays.asList(obj("method", "Cash", "amount", 1_350_000, "received", 1_400_000, "change_due", 50_000));
        for (int i = 0; i < 5; i++) {
            List<JSONObject> items = i == 0 ? rows : rows.subList(0, 2);
            File receipt = Artwork.receipt(context, sale, items, payments, obj("name", "Test store", "template", i, "receiptQr", 1), obj());
            BitmapFactory.Options info = new BitmapFactory.Options();
            info.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(receipt.getAbsolutePath(), info);
            assertEquals(1080, info.outWidth);
            assertTrue(info.outHeight > (i == 0 ? 10_000 : 1500));
            Bitmap image = Artwork.preview(receipt);
            assertNotNull(image);
            image.recycle();
        }
    }

    @Test public void galleryPhotoCanBeReadCroppedRotatedAndStoredAsAnOptimizedImage() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        Bitmap picture = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888);
        picture.eraseColor(0xffb4fa55);
        File source = File.createTempFile("marketdesk-photo", ".png", context.getCacheDir());
        try {
            try (java.io.OutputStream out = new java.io.FileOutputStream(source)) {
                assertTrue(picture.compress(Bitmap.CompressFormat.PNG, 100, out));
            }
            Bitmap original = Photo.read(context, android.net.Uri.fromFile(source));
            assertEquals(640, original.getWidth());
            Bitmap rotated = Photo.rotate(original);
            assertEquals(480, rotated.getWidth());
            Bitmap cropped = Photo.crop(rotated);
            assertEquals(cropped.getWidth(), cropped.getHeight());
            assertEquals(480, Photo.full(Photo.encode(cropped)).getWidth());
        } finally { source.delete(); picture.recycle(); }
    }

    private static String decode(Bitmap image) throws Exception {
        int width = image.getWidth(), height = image.getHeight();
        int[] colors = new int[width * height];
        image.getPixels(colors, 0, width, 0, 0, width, height);
        return new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(width, height, colors)))).getText();
    }
}
