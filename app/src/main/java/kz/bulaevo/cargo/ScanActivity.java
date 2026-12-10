package kz.bulaevo.cargo;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.camera.view.PreviewView;

/**
 * Запасной вариант: сканер на весь экран (если система не даёт камеру прямо в клавиатуре).
 * Считывает один код и закрывается — код вставится в поле, когда клавиатура снова откроется.
 */
public class ScanActivity extends Activity implements ScannerController.Listener {
    private final SimpleLifecycle life = new SimpleLifecycle();
    private Prefs prefs;
    private Feedback feedback;
    private ScannerController scanner;
    private PreviewView preview;
    private ScanOverlay overlay;
    private TextView status;
    private TextView torchBtn;
    private boolean done;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = new Prefs(this);
        feedback = new Feedback(this, prefs);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        preview = new PreviewView(this);
        preview.setScaleType(PreviewView.ScaleType.FILL_CENTER);
        root.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        overlay = new ScanOverlay(this);
        overlay.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_UP && scanner != null) {
                scanner.focusAt(e.getX(), e.getY());
                v.performClick();
            }
            return true;
        });
        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));

        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(16), dp(10), dp(16), dp(10));
        status.setBackground(Ui.round(0xA6000000, dp(10)));
        status.setText("Включаю камеру…");
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        slp.topMargin = dp(40);
        root.addView(status, slp);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER);
        torchBtn = button("🔦 Фонарик", 0xB0000000);
        torchBtn.setOnClickListener(v -> {
            boolean on = scanner != null && scanner.toggleTorch();
            torchBtn.setBackground(Ui.button(this, on ? 0xE0E0A000 : 0xB0000000));
        });
        TextView close = button("✕ Закрыть", 0xB0000000);
        close.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(150), dp(54));
        blp.setMargins(dp(8), 0, dp(8), 0);
        buttons.addView(torchBtn, blp);
        buttons.addView(close, new LinearLayout.LayoutParams(blp));
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        bl.bottomMargin = dp(40);
        root.addView(buttons, bl);
        setContentView(root);

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 2);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            status.setText("Нужно разрешение на камеру");
            return;
        }
        life.resume();
        scanner = new ScannerController(this, life, preview, prefs, this);
        scanner.start();
    }

    @Override
    protected void onPause() {
        if (scanner != null) {
            scanner.stop();
            scanner = null;
        }
        life.pause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        life.destroy();
        feedback.release();
        super.onDestroy();
    }

    @Override
    public void onScanAccepted(String code, int count) {
        if (done) return;
        done = true;
        feedback.ok();
        CargoKeyboard.pendingCode = code;
        overlay.flash(KeyboardView.GREEN);
        status.setText("✓ " + code);
        status.setTextColor(0xFF7CF0A6);
        preview.postDelayed(this::finish, 300);
    }

    @Override
    public void onScanDuplicate(String code) {
    }

    @Override
    public void onCameraStarted(boolean hasTorch) {
        status.setText("Наведите на штрихкод");
        torchBtn.setVisibility(hasTorch ? android.view.View.VISIBLE : android.view.View.GONE);
    }

    @Override
    public void onCameraError(String message, boolean fatal) {
        status.setText(message);
    }

    private TextView button(String label, int color) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.button(this, color));
        return t;
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }
}
