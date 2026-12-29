package com.marketdesk.pos;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.widget.ImageView;

final class Brand {
    private static Bitmap logo;

    private Brand() {}

    static boolean supplied(Context context) { return context.getResources().getBoolean(R.bool.marketdesk_uses_supplied_logo); }

    static ImageView image(Context context) {
        ImageView view = new ImageView(context);
        view.setImageResource(R.drawable.marketdesk_logo);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setContentDescription(context.getString(R.string.app_name));
        return view;
    }

    static synchronized Bitmap bitmap(Context context) {
        if (!supplied(context)) return null;
        if (logo == null) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 2;
            logo = BitmapFactory.decodeResource(context.getResources(), R.drawable.marketdesk_logo, options);
        }
        return logo;
    }

    static void fit(Canvas canvas, Bitmap image, RectF area, Paint brush) {
        float scale = Math.min(area.width() / image.getWidth(), area.height() / image.getHeight());
        float width = image.getWidth() * scale, height = image.getHeight() * scale;
        RectF target = new RectF(area.centerX() - width / 2, area.centerY() - height / 2,
                area.centerX() + width / 2, area.centerY() + height / 2);
        canvas.drawBitmap(image, null, target, brush);
    }
}
