package kz.bulaevo.cargo;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Rect;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

/**
 * Помощник для кнопок ◀ ▶: находит адресную строку браузера (Chrome и похожие)
 * и проводит по ней пальцем влево/вправо — Chrome так переключает вкладки.
 * Ничего не читает, кроме положения адресной строки, и ничего не сохраняет.
 */
public class TabSwitchService extends AccessibilityService {
    static volatile TabSwitchService instance;
    private static final String[] BAR_IDS = {"url_bar", "location_bar", "toolbar", "control_container"};

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        Log.i(CargoKeyboard.TAG, "tab helper connected");
    }

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    boolean switchTab(boolean next) {
        Rect bar = findBar();
        if (bar == null) {
            Log.i(CargoKeyboard.TAG, "tab helper: address bar not found");
            return false;
        }
        float y = bar.exactCenterY();
        float right = bar.left + bar.width() * 0.85f;
        float left = bar.left + bar.width() * 0.15f;
        Path p = new Path();
        if (next) {
            p.moveTo(right, y);
            p.lineTo(left, y);
        } else {
            p.moveTo(left, y);
            p.lineTo(right, y);
        }
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 220))
                .build();
        return dispatchGesture(g, null, null);
    }

    private Rect findBar() {
        Rect r = barIn(getRootInActiveWindow());
        if (r != null) return r;
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            for (AccessibilityWindowInfo w : windows) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                r = barIn(w.getRoot());
                if (r != null) return r;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private Rect barIn(AccessibilityNodeInfo root) {
        if (root == null || root.getPackageName() == null) return null;
        String pkg = root.getPackageName().toString();
        if (pkg.equals(getPackageName())) return null;
        for (String id : BAR_IDS) {
            List<AccessibilityNodeInfo> found = root.findAccessibilityNodeInfosByViewId(pkg + ":id/" + id);
            if (found == null) continue;
            for (AccessibilityNodeInfo n : found) {
                if (!n.isVisibleToUser()) continue;
                Rect r = new Rect();
                n.getBoundsInScreen(r);
                if (r.width() > 200 && r.height() > 20 && r.top >= 0) return r;
            }
        }
        return null;
    }
}
