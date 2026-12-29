package com.marketdesk.pos;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.net.Uri;
import android.util.LruCache;
import androidx.exifinterface.media.ExifInterface;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;

final class Photo {
    private static final LruCache<String, Bitmap> THUMBNAILS = new LruCache<>(6 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap bitmap) { return bitmap.getAllocationByteCount(); }
    };

    static Bitmap read(Context context, Uri uri) throws Exception {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream input = context.getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(input, null, options); }
        if (options.outWidth <= 0) throw new IllegalArgumentException("Choose a supported image.");
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1400) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        Bitmap picture;
        try (InputStream input = context.getContentResolver().openInputStream(uri)) { picture = BitmapFactory.decodeStream(input, null, options); }
        if (picture == null) throw new IllegalArgumentException("Could not open the image.");
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            ExifInterface exif = new ExifInterface(input);
            Matrix matrix = new Matrix();
            if (exif.isFlipped()) matrix.postScale(-1, 1);
            matrix.postRotate(exif.getRotationDegrees());
            if (!matrix.isIdentity()) picture = Bitmap.createBitmap(picture, 0, 0, picture.getWidth(), picture.getHeight(), matrix, true);
        } catch (java.io.IOException ignored) { }
        return picture;
    }

    static Bitmap rotate(Bitmap image) {
        Matrix matrix = new Matrix();
        matrix.postRotate(90);
        return Bitmap.createBitmap(image, 0, 0, image.getWidth(), image.getHeight(), matrix, true);
    }

    static Bitmap crop(Bitmap image) {
        int size = Math.min(image.getWidth(), image.getHeight());
        return Bitmap.createBitmap(image, (image.getWidth() - size) / 2, (image.getHeight() - size) / 2, size, size);
    }

    static String encode(Bitmap source) {
        float scale = Math.min(1f, 800f / Math.max(source.getWidth(), source.getHeight()));
        Bitmap image = Bitmap.createScaledBitmap(source, Math.max(1, Math.round(source.getWidth() * scale)),
                Math.max(1, Math.round(source.getHeight() * scale)), true);
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        image.compress(Bitmap.CompressFormat.JPEG, 80, stream);
        return Secrets.encode(stream.toByteArray());
    }

    static Bitmap full(String encoded) {
        byte[] bytes = Secrets.decode(encoded);
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
    }

    static Bitmap thumbnail(String encoded) {
        if (encoded.isEmpty()) return null;
        String key = encoded.length() + ":" + encoded.hashCode();
        Bitmap result = THUMBNAILS.get(key);
        if (result != null) return result;
        byte[] bytes = Secrets.decode(encoded);
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 2;
        result = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (result != null) THUMBNAILS.put(key, result);
        return result;
    }
}
