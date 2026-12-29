package com.marketdesk.pos;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import com.google.zxing.BarcodeFormat;
import org.json.JSONObject;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

import static com.marketdesk.pos.Json.*;

final class Artwork {
    static final String[] TEMPLATES = {"Black and Neon Green", "Emerald Luxury", "Minimal White", "Modern Supermarket", "Classic Thermal Print"};
    private static final int WIDTH = 1080, MARGIN = 66, CONTENT = WIDTH - MARGIN * 2;
    private static final int GREEN = 0xffb4fa55;
    private static final int BLACK = 0xff050706;
    private static final int INK = 0xff101812;
    private static final int SOFT = 0xff506058;
    private static final Typeface DISPLAY = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final Typeface REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);
    private static final Typeface MONO = Typeface.create("monospace", Typeface.NORMAL);

    private interface Render { void draw(Canvas canvas) throws Exception; }
    private record Element(int start, int end, Render content) {}

    private static final class Sheet {
        final List<Element> elements = new ArrayList<>();
        final int bg;
        int y;
        Sheet(int bg) { this.bg = bg; }
        void add(int height, Render render) {
            int top = y;
            elements.add(new Element(top, top + height, canvas -> {
                canvas.save();
                canvas.translate(0, top);
                try { render.draw(canvas); } finally { canvas.restore(); }
            }));
            y += height;
        }
        void space(int pixels) { y += pixels; }

        void wrapped(String value, int size, int color, Typeface font) {
            if (value.trim().isEmpty()) return;
            StaticLayout text = wrappedLayout(value, CONTENT, size, color, font);
            add(text.getHeight() + 12, canvas -> {
                canvas.translate(MARGIN, 0);
                text.draw(canvas);
            });
        }

        void pair(String label, String value, int size, int color, Typeface font) {
            TextPaint paint = style(size, color, font);
            int valueWidth = (int) Math.min(CONTENT * .58f, Math.ceil(paint.measureText(value)));
            StaticLayout left = wrappedLayout(label, Math.max(100, CONTENT - valueWidth - 25), size, color, font);
            StaticLayout right = StaticLayout.Builder.obtain(value, 0, value.length(), paint, Math.max(1, valueWidth + 1))
                    .setAlignment(Layout.Alignment.ALIGN_OPPOSITE).setIncludePad(false).build();
            add(Math.max(left.getHeight(), right.getHeight()) + 16, canvas -> {
                canvas.save();
                canvas.translate(MARGIN, 0);
                left.draw(canvas);
                canvas.restore();
                canvas.translate(WIDTH - MARGIN - valueWidth - 1, 0);
                right.draw(canvas);
            });
        }

        void rule(int color) {
            add(27, canvas -> canvas.drawLine(MARGIN, 8, WIDTH - MARGIN, 8, style(20, color, REGULAR)));
        }

        void render(Canvas canvas, int top, int height) throws Exception {
            canvas.drawColor(bg);
            canvas.translate(0, -top);
            for (Element element : elements) {
                if (element.end() > top && element.start() < top + height) element.content().draw(canvas);
            }
        }
    }

    private static TextPaint style(int size, int color, Typeface face) {
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        paint.setTypeface(face);
        paint.setTextSize(size);
        paint.setColor(color);
        return paint;
    }

    private static StaticLayout wrappedLayout(String value, int width, int size, int color, Typeface face) {
        return StaticLayout.Builder.obtain(value, 0, value.length(), style(size, color, face), width)
                .setIncludePad(false).setLineSpacing(4, 1f).build();
    }

    static File receipt(Context context, JSONObject sale, List<JSONObject> items, List<JSONObject> payments,
                        JSONObject details, JSONObject refund) throws Exception {
        int template = details.optInt("template", 0);
        int customAccent = color(s(details, "accent"), GREEN);
        int header = switch (template) { case 0 -> BLACK; case 1 -> 0xff073a2c; case 3 -> 0xffe3f8d8; default -> Color.WHITE; };
        int onHeader = template <= 1 ? Color.WHITE : INK;
        int accent = switch (template) { case 1 -> 0xff6cf3ba; case 2, 4 -> INK; case 3 -> 0xff14532d; default -> customAccent; };
        int body = template == 0 ? 0xfff0f6ed : template == 1 ? 0xffe8f4ef : Color.WHITE;
        int rule = template == 4 ? 0xff515151 : 0xffbdcdbf;
        String currency = s(sale, "currency");
        boolean refunded = n(sale, "refunded") != 0;
        String status = refunded ? "REFUNDED" : "PAYMENT RECEIVED";
        Sheet sheet = new Sheet(body);
        String name = details.optString("name", "MarketDesk");
        Bitmap logo = Photo.thumbnail(s(details, "logo"));
        Bitmap official = Brand.bitmap(context);
        int inset = official == null ? 134 : 210;
        int storeLogoSpace = official != null && logo != null ? 112 : 0;
        StaticLayout brand = wrappedLayout(name, CONTENT - inset - storeLogoSpace, 62, onHeader, DISPLAY);
        int headerHeight = Math.max(270, brand.getHeight() + 150);
        sheet.add(headerHeight, canvas -> {
            canvas.drawRect(0, 0, WIDTH, headerHeight, style(20, header, REGULAR));
            if (template != 4) {
                Paint lines = style(18, (onHeader & 0x00ffffff) | 0x17000000, MONO);
                for (int x = 725; x < 1170; x += 28) canvas.drawLine(x, 0, x - 230, headerHeight, lines);
            }
            Paint badge = style(24, accent, MONO);
            Paint bitmap = style(24, accent, REGULAR);
            if (official != null) {
                Brand.fit(canvas, official, new RectF(MARGIN, 34, MARGIN + 188, 222), bitmap);
                if (logo != null) Brand.fit(canvas, logo, new RectF(WIDTH - MARGIN - 102, 56, WIDTH - MARGIN, 158), bitmap);
            } else {
                canvas.drawRoundRect(MARGIN, 53, MARGIN + 104, 157, 22, 22, badge);
                if (logo != null) Brand.fit(canvas, logo, new RectF(MARGIN + 7, 60, MARGIN + 97, 150), bitmap);
                else mark(canvas, MARGIN + 18, 67, 68, header == Color.WHITE ? Color.WHITE : BLACK);
            }
            canvas.save();
            canvas.translate(MARGIN + inset, 56);
            brand.draw(canvas);
            canvas.restore();
            canvas.drawText("SALES RECEIPT", MARGIN + inset, 104 + brand.getHeight(), style(24, accent, MONO));
            canvas.drawRect(0, headerHeight - 8, WIDTH, headerHeight, badge);
        });
        sheet.space(42);
        sheet.add(74, canvas -> {
            int fill = refunded ? 0xfffbe5df : 0xffdbefd4;
            int text = refunded ? 0xff802713 : 0xff14532d;
            canvas.drawRoundRect(MARGIN, 0, MARGIN + 380, 53, 26, 26, style(26, fill, DISPLAY));
            canvas.drawCircle(MARGIN + 28, 27, 6, style(20, text, DISPLAY));
            canvas.drawText(status, MARGIN + 46, 36, style(25, text, DISPLAY));
        });
        sheet.wrapped(s(details, "address"), 30, INK, REGULAR);
        String contact = android.text.TextUtils.join("  ·  ", java.util.Arrays.asList(s(details, "phone"), s(details, "email")).stream()
                .filter(value -> !value.isEmpty()).toArray(String[]::new));
        sheet.wrapped(contact, 27, SOFT, REGULAR);
        if (!s(details, "gst").isEmpty()) sheet.wrapped("GSTIN " + s(details, "gst"), 27, SOFT, MONO);
        sheet.space(20);
        sheet.wrapped(s(sale, "number"), 29, INK, MONO);
        sheet.pair("Date and time", Dates.format(n(sale, "time"), "dd MMM yyyy, HH:mm:ss z"), 28, SOFT, REGULAR);
        sheet.pair("Customer", s(sale, "name"), 28, SOFT, REGULAR);
        if (!s(sale, "phone").isEmpty()) sheet.pair("Mobile", s(sale, "phone"), 28, SOFT, REGULAR);
        sheet.pair("Customer Card", details.optString("membership", "").isEmpty() ? "—" : s(details, "membership"), 28, SOFT, REGULAR);
        sheet.pair("Loyalty points", Long.toString(n(details, "loyaltyPoints")), 28, SOFT, REGULAR);
        sheet.rule(rule);
        sheet.pair("ITEMS", "AMOUNT", 26, SOFT, MONO);
        for (JSONObject item : items) {
            sheet.wrapped(s(item, "name"), 34, INK, DISPLAY);
            sheet.pair(n(item, "quantity") + " × " + Money.format(n(item, "price"), currency),
                    Money.format(n(item, "total"), currency), 31, INK, REGULAR);
            long discount = n(item, "discount") + n(item, "loyalty");
            if (discount > 0) sheet.pair("Item and loyalty discounts", Money.format(discount, currency), 24, SOFT, REGULAR);
            if (n(item, "tax") > 0) sheet.pair("Item tax", Money.format(n(item, "tax"), currency), 24, SOFT, REGULAR);
            sheet.space(13);
        }
        sheet.rule(rule);
        sheet.pair("Subtotal", Money.format(n(sale, "subtotal"), currency), 33, INK, REGULAR);
        sheet.pair("Discounts", Money.format(-n(sale, "discount"), currency), 31, SOFT, REGULAR);
        sheet.pair(currency.equals("INR") ? "GST" : "Tax", Money.format(n(sale, "tax"), currency), 31, SOFT, REGULAR);
        sheet.space(10);
        sheet.rule(rule);
        sheet.pair("TOTAL", Money.format(n(sale, "total"), currency), 54, INK, DISPLAY);
        sheet.space(25);
        for (JSONObject payment : payments) {
            String method = s(payment, "method");
            sheet.pair(method, Money.format(n(payment, "amount"), currency), 32, INK, DISPLAY);
            if (method.equals("Cash")) {
                sheet.pair("Cash received", Money.format(n(payment, "received"), currency), 29, SOFT, REGULAR);
                sheet.pair("Change returned", Money.format(n(payment, "change_due"), currency), 29, SOFT, REGULAR);
            }
            if (method.equals("UPI")) sheet.wrapped("UPI ref " + s(payment, "reference"), 25, SOFT, MONO);
        }
        JSONObject wallet = child(details, "wallet");
        if (wallet.length() > 0) {
            sheet.pair("Previous wallet balance", Money.format(n(wallet, "before_balance"), "INR"), 28, SOFT, REGULAR);
            sheet.pair("Wallet amount deducted", Money.format(n(wallet, "amount"), "INR"), 28, INK, DISPLAY);
            sheet.pair("Remaining wallet balance", Money.format(n(wallet, "after_balance"), "INR"), 28, SOFT, REGULAR);
            sheet.pair("Loyalty points earned", Long.toString(n(details, "pointsEarned")), 28, SOFT, REGULAR);
            sheet.wrapped("Wallet transaction  " + s(wallet, "id"), 24, INK, MONO);
            if (refunded) sheet.pair("Returned to wallet", Money.format(n(wallet, "amount"), "INR"), 28, INK, DISPLAY);
        }
        if (!s(sale, "card").isEmpty()) sheet.pair("Reward balance after sale", Money.format(n(sale, "balance"), currency), 27, SOFT, REGULAR);
        if (refunded) {
            sheet.pair("Refunded amount", Money.format(n(refund, "amount"), currency), 30, INK, DISPLAY);
            sheet.wrapped("Refund recorded " + Dates.format(n(refund, "time"), "dd MMM yyyy HH:mm") + " · " + s(refund, "reason"), 25, SOFT, REGULAR);
        }
        sheet.rule(rule);
        sheet.wrapped(details.optString("thankyou", "Thank you for shopping with us!"), 38, INK, DISPLAY);
        sheet.wrapped("Verification reference  " + s(sale, "number"), 25, SOFT, MONO);
        if (n(details, "receiptQr") == 1) sheet.add(240, canvas -> Codes.draw(canvas,
                "MARKETDESK:RECEIPT:" + s(sale, "number"), BarcodeFormat.QR_CODE, MARGIN, 8, 215, 215));
        sheet.wrapped("Powered by Yamik MarketDesk", 25, SOFT, MONO);
        sheet.space(46);
        return png(context, s(sale, "number") + (refunded ? "-refunded" : "") + ".png", sheet);
    }

    static File labels(Context context, String brand, String barcode, String name, String price,
                       BarcodeFormat format, int copies) throws Exception {
        if (barcode.isEmpty()) throw new IllegalArgumentException("Add or enter a barcode.");
        Sheet sheet = new Sheet(Color.WHITE);
        for (int i = 0; i < copies; i++) {
            sheet.space(36);
            sheet.wrapped(brand, 42, INK, DISPLAY);
            int height = format == BarcodeFormat.QR_CODE ? 420 : 260;
            sheet.add(height + 20, canvas -> Codes.draw(canvas, barcode, format, MARGIN, 0, CONTENT, height));
            sheet.wrapped(barcode, 41, Color.BLACK, MONO);
            sheet.wrapped(name, 33, INK, DISPLAY);
            sheet.wrapped(price, 30, SOFT, REGULAR);
            sheet.rule(0xffa1a6a1);
        }
        return png(context, "MarketDesk-labels-" + Store.id().substring(0, 8) + ".png", sheet);
    }

    record WalletCard(File front, File back, File both) {}

    static WalletCard walletCard(Context context, JSONObject customer, JSONObject wallet, long points) throws Exception {
        Bitmap mark = Brand.bitmap(context);
        String number = s(wallet, "number");
        Render front = canvas -> {
            walletBackground(canvas);
            if (mark != null) Brand.fit(canvas, mark, new RectF(62, 56, 192, 186), style(30, GREEN, DISPLAY));
            canvas.drawText("YAMIK MARKETDESK", 218, 105, style(42, Color.WHITE, DISPLAY));
            canvas.drawText("STORE-ONLY PREPAID WALLET", 221, 150, style(25, GREEN, MONO));
            Paint metal = style(20, Color.WHITE, DISPLAY);
            metal.setShader(new android.graphics.LinearGradient(70, 240, 193, 327,
                    new int[]{0xfff3f6e8, 0xff7f946e, 0xffd5ddca}, null, android.graphics.Shader.TileMode.CLAMP));
            canvas.drawRoundRect(69, 236, 194, 321, 14, 14, metal);
            Paint circuit = style(20, 0xff4b5b44, REGULAR);
            circuit.setStrokeWidth(2);
            for (int y : new int[]{259, 278, 298}) {
                canvas.drawLine(70, y, 111, y, circuit);
                canvas.drawLine(151, y, 193, y, circuit);
            }
            circuit.setStyle(Paint.Style.STROKE);
            canvas.drawRoundRect(110, 245, 152, 312, 8, 8, circuit);
            walletLabel(canvas, "AVAILABLE BALANCE", Money.format(n(wallet, "balance"), "INR"), 570, 238, 37);
            String groups = number.replaceAll("(.{4})(?!$)", "$1  ");
            canvas.drawText(groups, 69, 383, style(42, Color.WHITE, MONO));
            walletLabel(canvas, "CUSTOMER", s(customer, "name"), 69, 450, 32);
            walletLabel(canvas, "MEMBERSHIP", s(customer, "level") + " · " + WalletStore.status(customer, wallet), 570, 450, 31);
            walletLabel(canvas, "JOINED", WalletStore.expiry(n(customer, "joined")), 69, 550, 26);
            walletLabel(canvas, "VALID THROUGH", WalletStore.expiry(n(customer, "expires")), 355, 550, 26);
            walletLabel(canvas, "LOYALTY POINTS", Long.toString(points), 735, 550, 26);
        };
        Render back = canvas -> {
            walletBackground(canvas);
            if (mark != null) Brand.fit(canvas, mark, new RectF(64, 72, 171, 179), style(22, GREEN, DISPLAY));
            canvas.drawText("CUSTOMER WALLET", 64, 240, style(45, Color.WHITE, DISPLAY));
            canvas.drawText("STORE-ONLY PREPAID CARD", 67, 291, style(25, GREEN, MONO));
            walletLabel(canvas, "INTERNAL MEMBERSHIP", WalletStore.masked(number), 67, 384, 37);
            canvas.drawText("Scan to identify the customer.", 67, 502, style(30, Color.WHITE, REGULAR));
            canvas.drawText("Payments require customer PIN approval.", 67, 553, style(23, 0xffc1cfbd, REGULAR));
            Codes.draw(canvas, Membership.PREFIX + s(customer, "membership"), BarcodeFormat.QR_CODE, 636, 133, 374, 374);
        };
        Sheet one = new Sheet(Color.WHITE), two = new Sheet(Color.WHITE), both = new Sheet(Color.WHITE);
        one.add(680, front); two.add(680, back); both.add(680, front); both.add(680, back);
        String prefix = "Wallet-" + number.substring(number.length() - 4) + "-" + Store.id().substring(0, 8);
        return new WalletCard(png(context, prefix + "-front.png", one), png(context, prefix + "-back.png", two),
                png(context, prefix + "-card.png", both));
    }

    private static void walletBackground(Canvas canvas) {
        RectF card = new RectF(24, 24, 1056, 656);
        Paint glass = style(20, Color.WHITE, DISPLAY);
        glass.setShader(new android.graphics.LinearGradient(40, 29, 1020, 643,
                new int[]{0xff17281e, 0xff070c09, 0xff1d3b27, 0xff050806}, null, android.graphics.Shader.TileMode.CLAMP));
        canvas.drawRoundRect(card, 45, 45, glass);
        glass.setShader(null);
        glass.setStyle(Paint.Style.STROKE);
        glass.setStrokeWidth(3);
        glass.setColor(0xff92c365);
        canvas.drawRoundRect(card, 45, 45, glass);
        Paint streak = style(22, 0x2669f36a, DISPLAY);
        streak.setStrokeWidth(2);
        canvas.drawLine(561, 57, 1018, 57, streak);
        canvas.drawLine(561, 65, 998, 65, streak);
    }

    private static void walletLabel(Canvas canvas, String label, String value, int x, int y, int size) {
        canvas.drawText(label, x, y, style(20, 0xffb4d1a4, MONO));
        TextPaint text = style(size, Color.WHITE, DISPLAY);
        canvas.drawText(android.text.TextUtils.ellipsize(value, text, 1010 - x,
                android.text.TextUtils.TruncateAt.END).toString(), x, y + size + 12, text);
    }

    static File walletHistory(Context context, String number, List<JSONObject> entries) throws Exception {
        Sheet sheet = new Sheet(Color.WHITE);
        sheet.space(35);
        sheet.wrapped("Yamik MarketDesk · Wallet transactions", 46, INK, DISPLAY);
        sheet.wrapped("Customer Card " + WalletStore.masked(number), 27, SOFT, MONO);
        if (entries.isEmpty()) sheet.wrapped("No matching transactions", 30, SOFT, REGULAR);
        for (JSONObject entry : entries) {
            sheet.rule(0xffdce7db);
            sheet.pair(s(entry, "kind") + " · " + s(entry, "status"), Money.format(n(entry, "amount"), "INR"), 35, INK, DISPLAY);
            sheet.wrapped(s(entry, "name") + " · " + Dates.format(n(entry, "time"), "dd MMM yyyy HH:mm:ss z"), 28, INK, REGULAR);
            sheet.wrapped("Transaction " + s(entry, "id"), 24, INK, MONO);
            sheet.pair("Previous balance", Money.format(n(entry, "before_balance"), "INR"), 28, SOFT, REGULAR);
            sheet.pair("Remaining balance", Money.format(n(entry, "after_balance"), "INR"), 28, SOFT, REGULAR);
            sheet.wrapped("Cashier: " + s(entry, "cashier") + "  ·  " + s(entry, "method"), 27, SOFT, REGULAR);
            if (!s(entry, "invoice").isEmpty()) sheet.wrapped("Invoice " + s(entry, "invoice"), 24, SOFT, MONO);
            if (!s(entry, "reference").isEmpty()) sheet.wrapped("Reference " + s(entry, "reference"), 24, SOFT, MONO);
            if (s(entry, "kind").equals("Renewal")) sheet.wrapped(WalletStore.expiry(n(entry, "old_expiry"))
                    + " → " + WalletStore.expiry(n(entry, "new_expiry")), 27, SOFT, REGULAR);
        }
        sheet.space(40);
        return png(context, "Wallet-history-" + number.substring(number.length() - 4) + ".png", sheet);
    }

    static File membership(Context context, JSONObject member, long points) throws Exception {
        Sheet sheet = new Sheet(BLACK);
        Bitmap official = Brand.bitmap(context);
        sheet.add(140, canvas -> {
            if (official == null) mark(canvas, MARGIN, 40, 80, GREEN);
            else Brand.fit(canvas, official, new RectF(MARGIN, 12, MARGIN + 118, 130), style(24, GREEN, REGULAR));
            canvas.drawText("YAMIK MARKETDESK  /  CUSTOMER CARD", MARGIN + 140, 82, style(30, GREEN, MONO));
        });
        sheet.wrapped(s(member, "name"), 48, Color.WHITE, DISPLAY);
        sheet.pair("Mobile", s(member, "phone"), 32, Color.WHITE, REGULAR);
        sheet.pair("Membership level", s(member, "level"), 32, Color.WHITE, REGULAR);
        sheet.pair("Joined", Dates.format(n(member, "joined"), "dd MMM yyyy"), 32, Color.WHITE, REGULAR);
        sheet.pair("Valid through", Dates.format(n(member, "expires"), "dd MMM yyyy"), 32, Color.WHITE, REGULAR);
        sheet.pair("Loyalty points", Long.toString(points), 32, Color.WHITE, REGULAR);
        String number = s(member, "membership");
        sheet.wrapped(number, 29, GREEN, MONO);
        sheet.add(310, canvas -> Codes.draw(canvas, "MARKETDESK:MEMBER:" + number,
                BarcodeFormat.QR_CODE, MARGIN, 8, 272, 272));
        return png(context, number + ".png", sheet);
    }

    static File reward(Context context, JSONObject card, String customer) throws Exception {
        Sheet sheet = new Sheet(BLACK);
        Bitmap official = Brand.bitmap(context);
        sheet.add(620, canvas -> {
            Paint edge = style(28, GREEN, DISPLAY);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(4);
            canvas.drawRoundRect(24, 24, 1056, 596, 38, 38, edge);
            Paint detail = style(22, 0xff21371b, MONO);
            for (int x = 545; x < 1050; x += 28) canvas.drawLine(x, 38, x - 250, 560, detail);
            if (official == null) mark(canvas, 62, 60, 70, GREEN);
            else Brand.fit(canvas, official, new RectF(59, 42, 183, 166), style(24, GREEN, REGULAR));
            canvas.drawText("MARKETDESK  /  STORE REWARDS", official == null ? 150 : 204, 110, style(29, GREEN, MONO));
            StaticLayout name = wrappedLayout(customer, 590, 44, Color.WHITE, DISPLAY);
            canvas.save();
            canvas.translate(64, 165);
            name.draw(canvas);
            canvas.restore();
            canvas.drawText(Money.format(n(card, "balance"), s(card, "currency")), 64, 375, style(76, GREEN, DISPLAY));
            canvas.drawText(s(card, "number"), 66, 443, style(38, Color.WHITE, MONO));
            canvas.drawText("Redemption code  ••••••", 66, 491, style(29, 0xffaab8aa, DISPLAY));
            canvas.drawText(Dates.format(n(card, "time"), "dd MMM yyyy") + (n(card, "frozen") == 1 ? "   ·   FROZEN" : "   ·   ACTIVE"),
                    66, 549, style(26, GREEN, MONO));
            Codes.draw(canvas, "MARKETDESK:REWARD:" + s(card, "number"), BarcodeFormat.QR_CODE, 726, 192, 274, 274);
        });
        return png(context, "MarketDesk-reward-" + s(card, "number") + ".png", sheet);
    }

    static void mark(Canvas canvas, int x, int y, int width, int color) {
        Paint paint = style(20, color, DISPLAY);
        float scale = width / 70f;
        canvas.save();
        canvas.translate(x, y);
        canvas.scale(scale, scale);
        canvas.drawRoundRect(7, 23, 63, 66, 9, 9, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(5);
        canvas.drawArc(23, 5, 47, 32, 180, 180, false, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color == GREEN ? BLACK : GREEN);
        for (int xBar : new int[]{19, 27, 33, 42, 48}) canvas.drawRect(xBar, 35, xBar + 3, 54, paint);
        canvas.restore();
    }

    private static int color(String value, int fallback) {
        if (value.isEmpty()) return fallback;
        try { return Color.parseColor(value); } catch (IllegalArgumentException e) { return fallback; }
    }

    static File exportFile(Context context, String name) throws Exception {
        File directory = new File(context.getCacheDir(), "exports");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IllegalStateException("Export directory is unavailable.");
        return new File(directory, name);
    }

    static Bitmap preview(File file) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        options.inSampleSize = 1;
        while (options.outHeight / options.inSampleSize > 4800) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), options);
    }

    private static File png(Context context, String filename, Sheet sheet) throws Exception {
        File file = exportFile(context, filename);
        File temporary = File.createTempFile("image-", ".tmp", file.getParentFile());
        Bitmap tile = Bitmap.createBitmap(WIDTH, 256, Bitmap.Config.ARGB_8888);
        int[] pixels = new int[WIDTH];
        byte[] scanline = new byte[WIDTH * 3 + 1];
        try {
            try (DataOutputStream output = new DataOutputStream(new FileOutputStream(temporary))) {
                output.writeLong(0x89504e470d0a1a0aL);
                java.nio.ByteBuffer header = java.nio.ByteBuffer.allocate(13);
                header.putInt(WIDTH).putInt(sheet.y).put((byte) 8).put((byte) 2);
                chunk(output, "IHDR", header.array(), 13);
                OutputStream chunks = new OutputStream() {
                    @Override public void write(int value) throws java.io.IOException { write(new byte[]{(byte) value}, 0, 1); }
                    @Override public void write(byte[] data, int offset, int length) throws java.io.IOException {
                        byte[] part = offset == 0 ? data : java.util.Arrays.copyOfRange(data, offset, offset + length);
                        chunk(output, "IDAT", part, length);
                    }
                };
                Deflater deflater = new Deflater(Deflater.BEST_SPEED);
                try {
                    DeflaterOutputStream zip = new DeflaterOutputStream(chunks, deflater, 32768);
                    for (int top = 0; top < sheet.y; top += tile.getHeight()) {
                        int height = Math.min(tile.getHeight(), sheet.y - top);
                        sheet.render(new Canvas(tile), top, height);
                        for (int row = 0; row < height; row++) {
                            tile.getPixels(pixels, 0, WIDTH, 0, row, WIDTH, 1);
                            for (int x = 0; x < WIDTH; x++) {
                                int value = pixels[x], offset = x * 3 + 1;
                                scanline[offset] = (byte) (value >> 16);
                                scanline[offset + 1] = (byte) (value >> 8);
                                scanline[offset + 2] = (byte) value;
                            }
                            zip.write(scanline);
                        }
                    }
                    zip.finish();
                } finally { deflater.end(); }
                chunk(output, "IEND", new byte[0], 0);
            }
            if (!temporary.renameTo(file)) throw new IllegalStateException("Could not finish writing the image.");
            return file;
        } finally {
            tile.recycle();
            temporary.delete();
        }
    }

    private static void chunk(DataOutputStream output, String type, byte[] data, int size) throws java.io.IOException {
        byte[] name = type.getBytes(StandardCharsets.US_ASCII);
        CRC32 crc = new CRC32();
        crc.update(name);
        crc.update(data, 0, size);
        output.writeInt(size);
        output.write(name);
        output.write(data, 0, size);
        output.writeInt((int) crc.getValue());
    }
}
