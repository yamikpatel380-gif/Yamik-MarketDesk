package com.marketdesk.pos;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

final class ScannerFrame extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    ScannerFrame(Context context) { super(context); }

    @Override protected void onDraw(Canvas canvas) {
        float width = getWidth(), height = getHeight();
        float left = width * .09f, right = width * .91f;
        float top = height * .32f, bottom = height * .63f;
        paint.setColor(0xa4050706);
        canvas.drawRect(0, 0, width, top, paint);
        canvas.drawRect(0, bottom, width, height, paint);
        canvas.drawRect(0, top, left, bottom, paint);
        canvas.drawRect(right, top, width, bottom, paint);
        paint.setColor(0xffb4fa55);
        paint.setStrokeWidth(4 * getResources().getDisplayMetrics().density);
        float corner = width * .065f;
        for (int column = 0; column < 2; column++) {
            float x = column == 0 ? left : right, xEnd = x + (column == 0 ? corner : -corner);
            canvas.drawLine(x, top, xEnd, top, paint);
            canvas.drawLine(x, top, x, top + corner, paint);
            canvas.drawLine(x, bottom, xEnd, bottom, paint);
            canvas.drawLine(x, bottom, x, bottom - corner, paint);
        }
        paint.setStrokeWidth(2 * getResources().getDisplayMetrics().density);
        paint.setColor(0xb6b4fa55);
        float progress = (SystemClock.uptimeMillis() % 2200L) / 2200f;
        float y = top + (bottom - top) * progress;
        canvas.drawLine(left + 4, y, right - 4, y, paint);
        postInvalidateDelayed(28);
    }
}
