package kz.bulaevo.cargo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

/** Рамка прицела и красная линия поверх камеры, вспышка цветом после скана. */
final class ScanOverlay extends View {
    private static final long FLASH_MS = 260;
    private final Paint corner = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint flashPaint = new Paint();
    private final float density;
    private long flashUntil;
    private int flashColor;

    ScanOverlay(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        corner.setColor(0xE6FFFFFF);
        corner.setStyle(Paint.Style.STROKE);
        corner.setStrokeWidth(3 * density);
        corner.setStrokeCap(Paint.Cap.ROUND);
        line.setColor(0xCCFF3B30);
        line.setStrokeWidth(2 * density);
    }

    void flash(int color) {
        flashColor = color;
        flashUntil = SystemClock.uptimeMillis() + FLASH_MS;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight();
        float bw = w * 0.72f, bh = h * 0.56f;
        float l = (w - bw) / 2f, t = (h - bh) / 2f, r = l + bw, b = t + bh;
        float s = 22 * density;
        cv.drawLine(l, t, l + s, t, corner);
        cv.drawLine(l, t, l, t + s, corner);
        cv.drawLine(r, t, r - s, t, corner);
        cv.drawLine(r, t, r, t + s, corner);
        cv.drawLine(l, b, l + s, b, corner);
        cv.drawLine(l, b, l, b - s, corner);
        cv.drawLine(r, b, r - s, b, corner);
        cv.drawLine(r, b, r, b - s, corner);
        cv.drawLine(l + 6 * density, h / 2f, r - 6 * density, h / 2f, line);
        long now = SystemClock.uptimeMillis();
        if (now < flashUntil) {
            flashPaint.setColor(flashColor);
            flashPaint.setAlpha((int) (120f * (flashUntil - now) / FLASH_MS));
            cv.drawRect(0, 0, w, h, flashPaint);
            postInvalidateOnAnimation();
        }
    }
}
