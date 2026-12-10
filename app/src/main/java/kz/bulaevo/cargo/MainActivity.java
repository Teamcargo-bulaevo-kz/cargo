package kz.bulaevo.cargo;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** Экран настройки и проверки клавиатуры. */
public class MainActivity extends Activity {
    static final String EXTRA_ASK_CAMERA = "ask_camera";
    static final String EXTRA_TEST = "test";

    private static final int BG = 0xFF101317, CARD = 0xFF1B2026, TEXT = 0xFFFFFFFF, DIM = 0xFFA0AAB4,
            GREEN = 0xFF1FA855, RED = 0xFFFF6B5E;

    private Prefs prefs;
    private ClipHistory history;
    private EditText testField;
    private TextView results;
    private TextView stIme, stSel, stCam;
    private final EditText[] linkName = new EditText[3];
    private final EditText[] linkUrl = new EditText[3];
    private final StringBuilder received = new StringBuilder();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        history = new ClipHistory(this);
        setContentView(build());
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) refreshStatus();
    }

    private void handleIntent(Intent i) {
        if (i == null) return;
        if (i.getBooleanExtra(EXTRA_ASK_CAMERA, false)) askCamera();
        if (i.getBooleanExtra(EXTRA_TEST, false)) {
            getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            testField.requestFocus();
            testField.postDelayed(() -> {
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(testField, InputMethodManager.SHOW_FORCED);
            }, 700);
        }
    }

    private ScrollView build() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        sv.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(18), dp(16), dp(24));
        sv.addView(root);

        TextView title = text("Карго-клавиатура", 24, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        root.addView(text("Сканер штрихкодов прямо в клавиатуре. Код сам вставляется в поле, где стоит курсор, "
                + "и нажимается Enter — как ручным сканером.", 14, DIM));

        // ---- Проверка ----
        section(root, "Проверка");
        testField = new EditText(this);
        testField.setSingleLine(true);
        testField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        testField.setImeOptions(EditorInfo.IME_ACTION_DONE);
        testField.setHint("Нажмите сюда → 📷 Скан → наведите на штрихкод");
        testField.setTextColor(TEXT);
        testField.setHintTextColor(DIM);
        testField.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        testField.setBackground(Ui.round(CARD, dp(10)));
        testField.setPadding(dp(12), dp(12), dp(12), dp(12));
        testField.setOnEditorActionListener((v, actionId, event) -> {
            if (event != null && event.getAction() != KeyEvent.ACTION_DOWN) return true;
            onTestEnter(v.getText().toString());
            return true;
        });
        root.addView(testField, matchWrap(dp(6)));
        results = text("Принятые коды появятся здесь", 14, DIM);
        results.setTypeface(Typeface.MONOSPACE);
        root.addView(results, matchWrap(dp(6)));

        // ---- Настройка ----
        section(root, "Настройка (один раз)");
        stIme = status(root);
        button(root, "1. Включить клавиатуру «Карго»", () -> startSafe(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));
        stSel = status(root);
        button(root, "2. Выбрать «Карго» основной клавиатурой", () -> {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showInputMethodPicker();
        });
        stCam = status(root);
        button(root, "3. Разрешить камеру", this::askCamera);

        // ---- Кнопки-ссылки ----
        section(root, "Кнопки-ссылки (слева вверху клавиатуры)");
        root.addView(text("Две кнопки открывают нужные страницы в Chrome, например «Принять товары» и выдачу. "
                + "Быстрый способ: в Chrome нажмите на адресную строку → скопируйте адрес → на клавиатуре зажмите кнопку. "
                + "Или впишите здесь:", 13, DIM));
        for (int n = 1; n <= 2; n++) {
            linkName[n] = field("Название кнопки " + n, prefs.linkName(n), false);
            root.addView(linkName[n], matchWrap(dp(8)));
            linkUrl[n] = field("Адрес, например https://nord-cargo.kz/admin/...", prefs.linkUrl(n), true);
            root.addView(linkUrl[n], matchWrap(dp(4)));
        }
        button(root, "Сохранить кнопки-ссылки", this::saveLinks);
        root.addView(text("Каждая кнопка открывает свою вкладку и при повторном нажатии загружает страницу заново "
                + "(как закладка). Поэтому сначала сохраните принятое, потом переключайтесь.", 13, DIM));

        // ---- Как пользоваться ----
        section(root, "Как пользоваться");
        root.addView(text("• Нажмите в поле «штрих код» на сайте → на клавиатуре «📷 Скан» → наводите камеру на посылки "
                + "по очереди. Каждый код вставится и нажмётся Enter (зелёная вспышка и писк).\n"
                + "• Тот же код второй раз не вставится (оранжевая вспышка «Уже добавлен»).\n"
                + "• Плашки сверху — быстрая вставка: тап — вставить, долгое нажатие — вставить и Enter.\n"
                + "• Режим «Один» (кнопка справа на камере): после скана камера закрывается и сразу открываются "
                + "крупные цифры — вводить вес. В режиме «Серия» камера остаётся для следующих посылок.\n"
                + "• Кнопки «Приём» / «Выдача» слева вверху — открыть нужную страницу. Если сканер был открыт, "
                + "он сам откроется в новом поле.\n"
                + "• Справа на камере: 🔦 фонарик, ×2 приближение, «Серия/Один», «⏎ да/нет», ⌨ назад к буквам. "
                + "Тап по картинке — фокус.\n"
                + "• Долгое нажатие на 🌐 или ⚙ — переключиться на другую клавиатуру.", 14, TEXT));

        // ---- Настройки ----
        section(root, "Настройки");
        toggle(root, Prefs.ENTER, "Нажимать Enter после скана");
        toggle(root, Prefs.CLEAR, "Очищать поле перед вставкой кода");
        toggle(root, Prefs.SERIES, "Серийный режим (камера не закрывается)");
        toggle(root, Prefs.REOPEN, "Сканер сам открывается в новом поле, если был открыт");
        toggle(root, Prefs.QR, "Читать QR-коды тоже");
        toggle(root, Prefs.SOUND, "Звук");
        toggle(root, Prefs.VIBRO, "Вибрация");
        button(root, "Очистить список быстрой вставки", () -> {
            history.clear();
            results.setText("Список быстрой вставки очищен");
        });

        TextView ver = text("Версия " + versionName() + " · без интернета: камера и распознавание работают на телефоне", 12, DIM);
        ver.setGravity(Gravity.CENTER);
        root.addView(ver, matchWrap(dp(20)));
        return sv;
    }

    private void onTestEnter(String raw) {
        String t = raw.trim();
        if (t.isEmpty()) return;
        Log.i("CargoTest", "received: " + t);
        received.insert(0, "✓ " + t + "\n");
        results.setText(received.toString().trim());
        results.setTextColor(0xFF7CF0A6);
        testField.setText("");
    }

    private void refreshStatus() {
        if (stIme == null) return;
        boolean enabled = false;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            for (InputMethodInfo info : imm.getEnabledInputMethodList()) {
                if (getPackageName().equals(info.getPackageName())) enabled = true;
            }
        }
        String def = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        boolean selected = def != null && def.startsWith(getPackageName() + "/");
        boolean cam = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
        setStatus(stIme, enabled, "Клавиатура включена", "Клавиатура ещё не включена");
        setStatus(stSel, selected, "«Карго» выбрана основной", "«Карго» не выбрана основной");
        setStatus(stCam, cam, "Камера разрешена", "Камера не разрешена");
    }

    private void setStatus(TextView v, boolean ok, String yes, String no) {
        v.setText((ok ? "✅ " : "⬜ ") + (ok ? yes : no));
        v.setTextColor(ok ? 0xFF7CF0A6 : RED);
    }

    private void saveLinks() {
        StringBuilder bad = new StringBuilder();
        for (int n = 1; n <= 2; n++) {
            String raw = linkUrl[n].getText().toString().trim();
            String url = raw.isEmpty() ? "" : CargoKeyboard.normalizeUrl(raw);
            if (url == null) {
                bad.append(n).append(' ');
                continue;
            }
            prefs.setLink(n, linkName[n].getText().toString(), url);
            linkUrl[n].setText(url);
        }
        Toast.makeText(this, bad.length() == 0 ? "Кнопки сохранены"
                : "Не похоже на адрес страницы: кнопка " + bad.toString().trim(), Toast.LENGTH_LONG).show();
    }

    private EditText field(String hint, String value, boolean url) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setHint(hint);
        e.setText(value);
        e.setInputType(url ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
                : InputType.TYPE_CLASS_TEXT);
        e.setTextColor(TEXT);
        e.setHintTextColor(DIM);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        e.setBackground(Ui.round(CARD, dp(10)));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        return e;
    }

    private void askCamera() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshStatus();
    }

    private void startSafe(Intent i) {
        try {
            startActivity(i);
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private String versionName() {
        try {
            PackageInfo p = getPackageManager().getPackageInfo(getPackageName(), 0);
            return p.versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    // ---- мелочи интерфейса ----

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private void section(LinearLayout root, String title) {
        TextView t = text(title, 18, TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(t, matchWrap(dp(22)));
    }

    private TextView status(LinearLayout root) {
        TextView t = text("", 14, DIM);
        root.addView(t, matchWrap(dp(10)));
        return t;
    }

    private void button(LinearLayout root, String label, Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(TEXT);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setBackground(Ui.button(this, CARD));
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        b.setOnClickListener(v -> action.run());
        root.addView(b, matchWrap(dp(4)));
    }

    private void toggle(LinearLayout root, final String key, String label) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextColor(TEXT);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        s.setChecked(prefs.get(key));
        s.setPadding(0, dp(8), 0, dp(8));
        s.setOnCheckedChangeListener((b, on) -> prefs.set(key, on));
        root.addView(s, matchWrap(dp(2)));
    }

    private LinearLayout.LayoutParams matchWrap(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = top;
        return lp;
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }
}
