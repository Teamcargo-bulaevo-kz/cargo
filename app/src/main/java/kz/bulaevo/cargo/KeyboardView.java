package kz.bulaevo.cargo;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.camera.view.PreviewView;

import java.util.List;

/**
 * Вид клавиатуры: верхняя полоса (кнопки-ссылки, «Скан», быстрая вставка, ⚙),
 * под ней — либо клавиши, либо камера-сканер той же высоты.
 */
final class KeyboardView extends LinearLayout {
    static final int STATUS_INFO = 0, STATUS_OK = 1, STATUS_WARN = 2;
    static final int GREEN = 0xFF1FA855, ORANGE = 0xFFFF9F0A;

    private static final int BG = 0xFF14171B, KEY = 0xFF363B43, KEY_FN = 0xFF252930,
            CHIP_CLIP = 0xFF2C3846, CHIP_SCAN = 0xFF1C4A31, TEXT = 0xFFFFFFFF, TEXT_DIM = 0xFF9AA4AE,
            CTL = 0xB0000000;

    private static final String[] RU = {"йцукенгшщзх", "фывапролджэ", "ячсмитьбю"};
    private static final String[] EN = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
    private static final String[] SYM = {"@#₸_&-+()/", "*\"':;!?=%", "[]{}<>\\|~"};
    private static final String DIGITS = "1234567890";
    private static final int ROW_DP = 50;

    private final CargoKeyboard ime;
    private final Prefs prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable repeatDelete;

    private final LinearLayout keys;
    private final FrameLayout scanBox;
    private final PreviewView preview;
    private final ScanOverlay overlay;
    private final TextView status;
    private final LinearLayout errorBox;
    private final TextView errorText;
    private final TextView errorButton;
    private final TextView btnScan, btnTorch, btnZoom, btnMode, btnEnter, btnLink1, btnLink2;
    private final LinearLayout chips;
    private final HorizontalScrollView chipsScroll;

    private String lang;
    private boolean symbols;
    private int shift; // 0 — нет, 1 — одна заглавная, 2 — CAPS
    private boolean numpad;       // крупные цифры (вес)
    private boolean numpadSticky; // цифры остаются после одиночного скана, пока не нажать «АБВ»
    private long lastShiftTap;
    private Runnable errorAction;

    KeyboardView(CargoKeyboard ime, Prefs prefs) {
        super(ime);
        this.ime = ime;
        this.prefs = prefs;
        this.lang = prefs.lang();
        repeatDelete = new Runnable() {
            @Override
            public void run() {
                KeyboardView.this.ime.deleteOne();
                handler.postDelayed(this, 55);
            }
        };
        Context c = ime;
        setOrientation(VERTICAL);
        setBackgroundColor(BG);
        setPadding(0, dp(3), 0, dp(4));

        // ---- Верхняя полоса ----
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(2), 0, dp(2), 0);
        addView(bar, new LayoutParams(LayoutParams.MATCH_PARENT, dp(46)));

        btnLink1 = makeKey("", KEY_FN, 13);
        addBar(bar, btnLink1, dp(70), v -> ime.openLink(1));
        btnLink1.setOnLongClickListener(v -> {
            haptic(v);
            ime.saveLinkFromClipboard(1);
            return true;
        });
        btnLink2 = makeKey("", KEY_FN, 13);
        addBar(bar, btnLink2, dp(70), v -> ime.openLink(2));
        btnLink2.setOnLongClickListener(v -> {
            haptic(v);
            ime.saveLinkFromClipboard(2);
            return true;
        });
        btnScan = makeKey("📷 Скан", GREEN, 15);
        btnScan.setTypeface(Typeface.DEFAULT_BOLD);
        addBar(bar, btnScan, dp(84), v -> ime.toggleScanner());

        chipsScroll = new HorizontalScrollView(c);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        chipsScroll.setOverScrollMode(OVER_SCROLL_NEVER);
        chips = new LinearLayout(c);
        chips.setOrientation(HORIZONTAL);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        chipsScroll.addView(chips, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT));
        bar.addView(chipsScroll, new LayoutParams(0, dp(40), 1f));

        TextView gear = makeKey("⚙", KEY_FN, 18);
        addBar(bar, gear, dp(40), v -> ime.openApp(false));
        gear.setOnLongClickListener(v -> {
            ime.showImePicker();
            return true;
        });

        // ---- Клавиши или сканер ----
        FrameLayout content = new FrameLayout(c);
        addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, dp(5 * ROW_DP + 4)));

        keys = new LinearLayout(c);
        keys.setOrientation(VERTICAL);
        keys.setPadding(dp(2), dp(2), dp(2), 0);
        content.addView(keys, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        scanBox = new FrameLayout(c);
        scanBox.setBackgroundColor(Color.BLACK);
        scanBox.setVisibility(GONE);
        content.addView(scanBox, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        preview = new PreviewView(c);
        preview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        preview.setScaleType(PreviewView.ScaleType.FILL_CENTER);
        scanBox.addView(preview, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        overlay = new ScanOverlay(c);
        overlay.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                ime.focusAt(e.getX(), e.getY());
                v.performClick();
            }
            return true;
        });
        scanBox.addView(overlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        status = new TextView(c);
        status.setTextColor(TEXT);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        status.setSingleLine(true);
        status.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        status.setPadding(dp(10), dp(5), dp(10), dp(5));
        status.setBackground(Ui.round(0xA6000000, dp(8)));
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.START);
        slp.setMargins(dp(8), 0, dp(66), dp(8));
        scanBox.addView(status, slp);

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(VERTICAL);
        col.setGravity(Gravity.CENTER);
        btnTorch = addCtl(col, "🔦", v -> setTorch(ime.toggleTorch()));
        btnZoom = addCtl(col, "×1", v -> ((TextView) v).setText(ime.toggleZoom() > 1.5f ? "×2" : "×1"));
        btnMode = addCtl(col, "", v -> {
            prefs.set(Prefs.SERIES, !prefs.get(Prefs.SERIES));
            updateCtl();
        });
        btnEnter = addCtl(col, "", v -> {
            prefs.set(Prefs.ENTER, !prefs.get(Prefs.ENTER));
            updateCtl();
        });
        addCtl(col, "⌨", v -> ime.closeScanner());
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END);
        clp.setMargins(0, dp(2), dp(4), dp(2));
        scanBox.addView(col, clp);

        errorBox = new LinearLayout(c);
        errorBox.setOrientation(VERTICAL);
        errorBox.setGravity(Gravity.CENTER);
        errorBox.setPadding(dp(14), dp(10), dp(14), dp(12));
        errorBox.setBackground(Ui.round(0xE0101317, dp(10)));
        errorBox.setVisibility(GONE);
        errorText = new TextView(c);
        errorText.setTextColor(TEXT);
        errorText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        errorText.setGravity(Gravity.CENTER);
        errorBox.addView(errorText);
        errorButton = makeKey("", GREEN, 15);
        errorButton.setPadding(dp(16), dp(10), dp(16), dp(10));
        errorButton.setOnClickListener(v -> {
            if (errorAction != null) errorAction.run();
        });
        LayoutParams eblp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        eblp.topMargin = dp(10);
        errorBox.addView(errorButton, eblp);
        FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        elp.setMargins(dp(10), 0, dp(66), 0);
        scanBox.addView(errorBox, elp);

        updateCtl();
        refreshLinks();
        buildKeys();
    }

    /** Подписи кнопок-ссылок; без адреса кнопка серая. */
    void refreshLinks() {
        setLinkButton(btnLink1, 1);
        setLinkButton(btnLink2, 2);
    }

    private void setLinkButton(TextView b, int n) {
        b.setText(prefs.linkName(n));
        b.setEllipsize(TextUtils.TruncateAt.END);
        boolean set = !prefs.linkUrl(n).isEmpty();
        b.setTextColor(set ? TEXT : TEXT_DIM);
        b.setBackground(Ui.button(getContext(), set ? 0xFF24405E : KEY_FN));
    }

    // ================= Клавиши =================

    private void buildKeys() {
        keys.removeAllViews();
        if (numpad) {
            buildNumpad();
            return;
        }
        LinearLayout r0 = row();
        for (int i = 0; i < DIGITS.length(); i++) addChar(r0, String.valueOf(DIGITS.charAt(i)), 1f, KEY_FN, 19);

        String[] rows = symbols ? SYM : ("en".equals(lang) ? EN : RU);
        boolean upper = !symbols && shift > 0;

        LinearLayout r1 = row();
        addLetters(r1, rows[0], upper);

        LinearLayout r2 = row();
        float pad = rows[1].length() < rows[0].length() ? 0.5f : 0f;
        if (pad > 0) addSpace(r2, pad);
        addLetters(r2, rows[1], upper);
        if (pad > 0) addSpace(r2, pad);

        LinearLayout r3 = row();
        if (!symbols) {
            TextView sh = makeKey(shift == 2 ? "⇪" : "⇧", shift > 0 ? GREEN : KEY_FN, 20);
            addKey(r3, sh, 1.5f);
            sh.setOnClickListener(v -> {
                haptic(v);
                long now = SystemClock.uptimeMillis();
                if (shift == 1 && now - lastShiftTap < 350) shift = 2;
                else shift = shift == 0 ? 1 : 0;
                lastShiftTap = now;
                buildKeys();
            });
        } else {
            addSpace(r3, 0.5f);
        }
        addLetters(r3, rows[2], upper);
        addKey(r3, deleteKey(20), 1.5f);

        LinearLayout r4 = row();
        String abc = "en".equals(lang) ? "ABC" : "АБВ";
        TextView sym = makeKey(symbols ? abc : "?123", KEY_FN, 15);
        addKey(r4, sym, 1.5f);
        sym.setOnClickListener(v -> {
            haptic(v);
            symbols = !symbols;
            shift = 0;
            buildKeys();
        });
        addChar(r4, ",", 1f, KEY_FN, 20);
        TextView globe = makeKey("🌐", KEY_FN, 17);
        addKey(r4, globe, 1f);
        globe.setOnClickListener(v -> {
            haptic(v);
            cycleLang();
        });
        globe.setOnLongClickListener(v -> {
            ime.showImePicker();
            return true;
        });
        TextView space = makeKey("en".equals(lang) ? "English" : "Русский", KEY, 13);
        space.setTextColor(TEXT_DIM);
        addKey(r4, space, 4.5f);
        space.setOnClickListener(v -> {
            haptic(v);
            ime.commitChar(" ");
        });
        space.setOnLongClickListener(v -> {
            ime.showImePicker();
            return true;
        });
        addChar(r4, ".", 1f, KEY_FN, 20);
        TextView enter = makeKey("⏎", GREEN, 20);
        addKey(r4, enter, 1.5f);
        enter.setOnClickListener(v -> {
            haptic(v);
            ime.handleEnter();
        });
    }

    /** Крупные цифры для веса: 4 ряда на всю высоту. */
    private void buildNumpad() {
        String[][] digits = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}};
        String[] side = {null, ".", ","};
        for (int r = 0; r < 3; r++) {
            LinearLayout row = weightedRow();
            for (String d : digits[r]) addChar(row, d, 1f, KEY, 26);
            if (side[r] == null) addKey(row, deleteKey(22), 1f);
            else addChar(row, side[r], 1f, KEY_FN, 26);
        }
        LinearLayout last = weightedRow();
        TextView abc = makeKey("en".equals(lang) ? "ABC" : "АБВ", KEY_FN, 16);
        addKey(last, abc, 1f);
        abc.setOnClickListener(v -> {
            haptic(v);
            numpad = false;
            numpadSticky = false;
            buildKeys();
        });
        addChar(last, "0", 1f, KEY, 26);
        TextView scan = makeKey("📷", GREEN, 22);
        addKey(last, scan, 1f);
        scan.setOnClickListener(v -> {
            haptic(v);
            ime.openScanner();
        });
        TextView enter = makeKey("⏎", GREEN, 22);
        addKey(last, enter, 1f);
        enter.setOnClickListener(v -> {
            haptic(v);
            ime.handleEnter();
        });
    }

    private LinearLayout weightedRow() {
        LinearLayout r = new LinearLayout(getContext());
        r.setOrientation(HORIZONTAL);
        keys.addView(r, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));
        return r;
    }

    /** ⌫ с автоповтором при удержании. */
    private TextView deleteKey(int sp) {
        TextView del = makeKey("⌫", KEY_FN, sp);
        del.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.setPressed(true);
                    haptic(v);
                    ime.deleteOne();
                    handler.postDelayed(repeatDelete, 420);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.setPressed(false);
                    handler.removeCallbacks(repeatDelete);
                    return true;
                default:
                    return true;
            }
        });
        return del;
    }

    private void addLetters(LinearLayout row, String letters, boolean upper) {
        for (int i = 0; i < letters.length(); i++) {
            String s = String.valueOf(letters.charAt(i));
            addChar(row, upper ? s.toUpperCase() : s, 1f, KEY, 21);
        }
    }

    private void addChar(LinearLayout row, final String text, float weight, int color, int sp) {
        TextView k = makeKey(text, color, sp);
        addKey(row, k, weight);
        k.setOnClickListener(v -> {
            haptic(v);
            ime.commitChar(text);
            if (shift == 1) {
                shift = 0;
                buildKeys();
            }
        });
        final String alt = alternate(text);
        if (alt != null) {
            k.setOnLongClickListener(v -> {
                haptic(v);
                ime.commitChar(alt);
                if (shift == 1) {
                    shift = 0;
                    buildKeys();
                }
                return true;
            });
        }
    }

    private static String alternate(String s) {
        switch (s) {
            case "е": return "ё";
            case "Е": return "Ё";
            case "ь": return "ъ";
            case "Ь": return "Ъ";
            case ".": return ",";
            case ",": return "-";
            default: return null;
        }
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(getContext());
        r.setOrientation(HORIZONTAL);
        keys.addView(r, new LayoutParams(LayoutParams.MATCH_PARENT, dp(ROW_DP)));
        return r;
    }

    private void addKey(LinearLayout row, View v, float weight) {
        LayoutParams lp = new LayoutParams(0, LayoutParams.MATCH_PARENT, weight);
        lp.setMargins(dp(2.5f), dp(3), dp(2.5f), dp(3));
        row.addView(v, lp);
    }

    private void addSpace(LinearLayout row, float weight) {
        row.addView(new View(getContext()), new LayoutParams(0, LayoutParams.MATCH_PARENT, weight));
    }

    private TextView makeKey(String label, int color, int sp) {
        TextView t = new TextView(getContext());
        t.setText(label);
        t.setTextColor(TEXT);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setSingleLine(true);
        t.setBackground(Ui.button(getContext(), color));
        t.setSoundEffectsEnabled(false);
        return t;
    }

    private void addBar(LinearLayout bar, TextView v, int width, OnClickListener click) {
        LayoutParams lp = new LayoutParams(width, dp(40));
        lp.setMargins(dp(2), 0, dp(2), 0);
        bar.addView(v, lp);
        v.setOnClickListener(x -> {
            haptic(x);
            click.onClick(x);
        });
    }

    private TextView addCtl(LinearLayout col, String label, OnClickListener click) {
        TextView t = makeKey(label, CTL, 15);
        t.setOnClickListener(click);
        LayoutParams lp = new LayoutParams(dp(56), dp(42));
        lp.setMargins(0, dp(2), 0, dp(2));
        col.addView(t, lp);
        return t;
    }

    private void haptic(View v) {
        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
    }

    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    void cycleLang() {
        lang = "en".equals(lang) ? "ru" : "en";
        prefs.setLang(lang);
        symbols = false;
        shift = 0;
        buildKeys();
    }

    void onStartInput(EditorInfo info) {
        boolean wantNumpad = numpadSticky || isNumberField(info);
        boolean changed = shift != 0 || symbols || wantNumpad != numpad;
        shift = 0;
        symbols = false;
        numpad = wantNumpad;
        if (changed) buildKeys();
        refreshLinks();
    }

    static boolean isNumberField(EditorInfo info) {
        if (info == null) return false;
        int cls = info.inputType & InputType.TYPE_MASK_CLASS;
        return (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE) && !isPassword(info);
    }

    /** После одиночного скана: камера закрывается, сразу крупные цифры для веса. */
    void showNumpad() {
        numpad = true;
        numpadSticky = true;
        shift = 0;
        symbols = false;
        buildKeys();
        showKeys();
    }

    /** Обычные буквы (после ручного закрытия камеры). */
    void showLetters() {
        boolean changed = numpad;
        numpad = false;
        numpadSticky = false;
        if (changed) buildKeys();
        showKeys();
    }

    static boolean isPassword(EditorInfo info) {
        if (info == null) return false;
        int cls = info.inputType & InputType.TYPE_MASK_CLASS;
        int var = info.inputType & InputType.TYPE_MASK_VARIATION;
        if (cls == InputType.TYPE_CLASS_TEXT) {
            return var == InputType.TYPE_TEXT_VARIATION_PASSWORD
                    || var == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                    || var == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD;
        }
        return cls == InputType.TYPE_CLASS_NUMBER && var == InputType.TYPE_NUMBER_VARIATION_PASSWORD;
    }

    // ================= Быстрая вставка =================

    void refreshChips(List<ClipHistory.Item> items) {
        chips.removeAllViews();
        if (items.isEmpty()) {
            TextView hint = new TextView(getContext());
            hint.setText("тут будут скопированное и сканы");
            hint.setTextColor(TEXT_DIM);
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            hint.setGravity(Gravity.CENTER_VERTICAL);
            hint.setPadding(dp(8), 0, dp(8), 0);
            chips.addView(hint, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
            return;
        }
        for (final ClipHistory.Item it : items) {
            TextView t = makeKey(oneLine(it.text), it.scanned ? CHIP_SCAN : CHIP_CLIP, 14);
            t.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            t.setMaxWidth(dp(170));
            t.setPadding(dp(10), 0, dp(10), 0);
            t.setOnClickListener(v -> {
                haptic(v);
                ime.insertText(it.text);
            });
            t.setOnLongClickListener(v -> {
                haptic(v);
                ime.deliverAsScan(it.text);
                return true;
            });
            LayoutParams lp = new LayoutParams(LayoutParams.WRAP_CONTENT, dp(36));
            lp.setMargins(dp(3), 0, dp(3), 0);
            chips.addView(t, lp);
        }
        chipsScroll.post(() -> chipsScroll.scrollTo(0, 0));
    }

    private static String oneLine(String s) {
        String t = s.replaceAll("\\s+", " ").trim();
        return t.length() > 60 ? t.substring(0, 60) + "…" : t;
    }

    // ================= Сканер =================

    PreviewView preview() {
        return preview;
    }

    boolean isScannerShown() {
        return scanBox.getVisibility() == VISIBLE;
    }

    void showScanner() {
        numpadSticky = false;
        keys.setVisibility(GONE);
        scanBox.setVisibility(VISIBLE);
        hideScanError();
        btnScan.setText("⌨ Буквы");
        btnZoom.setText("×1");
        setTorch(false);
        updateCtl();
    }

    void showKeys() {
        handler.removeCallbacks(repeatDelete);
        scanBox.setVisibility(GONE);
        keys.setVisibility(VISIBLE);
        btnScan.setText("📷 Скан");
    }

    void setScanStatus(String text, int kind) {
        status.setText(text);
        status.setTextColor(kind == STATUS_OK ? 0xFF7CF0A6 : kind == STATUS_WARN ? 0xFFFFC266 : TEXT);
    }

    void flash(boolean ok) {
        overlay.flash(ok ? GREEN : ORANGE);
    }

    void setTorch(boolean on) {
        btnTorch.setBackground(Ui.button(getContext(), on ? 0xE0E0A000 : CTL));
    }

    void setTorchAvailable(boolean has) {
        btnTorch.setVisibility(has ? VISIBLE : GONE);
    }

    void showScanError(String message, String action, Runnable onAction) {
        errorText.setText(message);
        errorButton.setText(action);
        errorButton.setVisibility(action == null ? GONE : VISIBLE);
        errorAction = onAction;
        errorBox.setVisibility(VISIBLE);
    }

    void hideScanError() {
        errorBox.setVisibility(GONE);
        errorAction = null;
    }

    private void updateCtl() {
        btnMode.setText(prefs.get(Prefs.SERIES) ? "Серия" : "Один");
        btnMode.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        btnEnter.setText(prefs.get(Prefs.ENTER) ? "⏎ да" : "⏎ нет");
        btnEnter.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacks(repeatDelete);
        super.onDetachedFromWindow();
    }
}
