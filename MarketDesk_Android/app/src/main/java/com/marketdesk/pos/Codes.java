package com.marketdesk.pos;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.common.BitMatrix;
import java.util.EnumMap;

final class Codes {
    static String upi(String address, String merchant, long amount, String reference) {
        if (!address.matches("[A-Za-z0-9._+\\-]+@[A-Za-z0-9.\\-]+"))
            throw new IllegalArgumentException("Set a valid merchant UPI ID in Settings.");
        if (amount <= 0) throw new IllegalArgumentException("UPI requires a positive amount.");
        return new Uri.Builder().scheme("upi").authority("pay").appendQueryParameter("pa", address)
                .appendQueryParameter("pn", merchant).appendQueryParameter("am", Money.decimal(amount))
                .appendQueryParameter("tr", reference).appendQueryParameter("cu", "INR").build().toString();
    }

    static Bitmap qr(String value, int size) throws Exception {
        Bitmap image = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        draw(new Canvas(image), value, BarcodeFormat.QR_CODE, 0, 0, size, size);
        return image;
    }

    static BitMatrix matrix(String value, BarcodeFormat format) throws Exception {
        EnumMap<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.MARGIN, format == BarcodeFormat.QR_CODE ? 4 : 24);
        if (format == BarcodeFormat.QR_CODE) hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        return new MultiFormatWriter().encode(value, format, 1, 1, hints);
    }

    static void draw(Canvas canvas, String value, BarcodeFormat format, int x, int y, int width, int height) throws Exception {
        BitMatrix code = matrix(value, format);
        int scale = width / code.getWidth();
        if (format == BarcodeFormat.QR_CODE) scale = Math.min(scale, height / code.getHeight());
        if (scale < 1) throw new IllegalArgumentException("This value is too long for the selected label.");
        int left = x + (width - code.getWidth() * scale) / 2;
        int heightScale = format == BarcodeFormat.QR_CODE ? scale : height;
        int top = y + (height - code.getHeight() * heightScale) / 2;
        Paint paint = new Paint();
        paint.setColor(Color.WHITE);
        canvas.drawRect(x, y, x + width, y + height, paint);
        paint.setColor(Color.BLACK);
        for (int row = 0; row < code.getHeight(); row++) {
            for (int column = 0; column < code.getWidth(); column++) {
                if (code.get(column, row)) canvas.drawRect(left + column * scale, top + row * heightScale,
                        left + (column + 1) * scale, top + (row + 1) * heightScale, paint);
            }
        }
    }
}
