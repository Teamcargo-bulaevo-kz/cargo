package kz.bulaevo.cargo;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;

/** Мелкие помощники для интерфейса, собранного кодом. */
final class Ui {
    private Ui() {
    }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    /** Фон кнопки: обычный цвет и посветлее при нажатии. */
    static Drawable button(Context c, int color) {
        float r = dp(c, 7);
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, round(lighten(color, 0.28f), r));
        s.addState(new int[]{}, round(color, r));
        return s;
    }

    static int lighten(int color, float k) {
        int a = (color >>> 24) & 0xFF;
        int r = (color >> 16) & 0xFF, g = (color >> 8) & 0xFF, b = color & 0xFF;
        r = r + Math.round((255 - r) * k);
        g = g + Math.round((255 - g) * k);
        b = b + Math.round((255 - b) * k);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
