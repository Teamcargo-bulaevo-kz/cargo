package kz.bulaevo.cargo;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ActivityNotFoundException;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.inputmethodservice.InputMethodService;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Browser;
import android.text.InputType;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.Toast;

import com.google.mlkit.vision.barcode.BarcodeScanner;
import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;

import java.io.InputStream;

/**
 * Клавиатура со встроенным сканером штрихкодов.
 * Отсканированный код вставляется в поле, где стоит курсор, и (по настройке) нажимается Enter —
 * так же, как это делает ручной сканер-пистолет.
 */
public class CargoKeyboard extends InputMethodService implements ScannerController.Listener {
    static final String TAG = "CargoKey";
    static final String DEBUG_ACTION = "kz.bulaevo.cargo.DEBUG";

    /** Код, считанный в отдельном окне сканера: вставляется, когда поле снова получит фокус. */
    static volatile String pendingCode;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final SimpleLifecycle life = new SimpleLifecycle();
    private final Runnable cameraWatchdog = this::onCameraSlow;

    private Prefs prefs;
    private ClipHistory history;
    private Feedback feedback;
    private KeyboardView kb;
    private ScannerController scanner;
    private boolean scannerWanted;
    private boolean cameraStarted;
    private boolean useFullScreenScanner;
    private int sessionCount;
    private ClipboardManager clipboard;
    private ClipboardManager.OnPrimaryClipChangedListener clipListener;
    private BroadcastReceiver debugReceiver;

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = new Prefs(this);
        history = new ClipHistory(this);
        feedback = new Feedback(this, prefs);
        clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipListener = this::readClipboard;
        if (clipboard != null) clipboard.addPrimaryClipChangedListener(clipListener);
        registerDebug();
    }

    @Override
    public View onCreateInputView() {
        stopCamera();
        kb = new KeyboardView(this, prefs);
        kb.refreshChips(history.items());
        return kb;
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        if (kb == null) return;
        kb.onStartInput(info);
        readClipboard();
        final String pending = pendingCode;
        if (pending != null) {
            pendingCode = null;
            main.postDelayed(() -> acceptCode(pending, false), 350);
        }
        if (scannerWanted && !useFullScreenScanner && !KeyboardView.isPassword(info)) {
            openScanner();
        } else {
            stopCamera();
            kb.showKeys();
        }
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        super.onFinishInputView(finishingInput);
        stopCamera();
        if (!prefs.get(Prefs.REOPEN)) scannerWanted = false;
    }

    @Override
    public void onWindowHidden() {
        super.onWindowHidden();
        stopCamera();
    }

    @Override
    public void onDestroy() {
        stopCamera();
        life.destroy();
        if (clipboard != null && clipListener != null) clipboard.removePrimaryClipChangedListener(clipListener);
        if (debugReceiver != null) {
            try {
                unregisterReceiver(debugReceiver);
            } catch (Exception ignored) {
            }
        }
        feedback.release();
        super.onDestroy();
    }

    // ================= Ввод текста =================

    void commitChar(String s) {
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) ic.commitText(s, 1);
    }

    void deleteOne() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        CharSequence sel = ic.getSelectedText(0);
        if (sel != null && sel.length() > 0) ic.commitText("", 1);
        else sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
    }

    void handleEnter() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        EditorInfo ei = getCurrentInputEditorInfo();
        if (ei != null) {
            int action = ei.imeOptions & EditorInfo.IME_MASK_ACTION;
            boolean multi = (ei.inputType & InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0;
            boolean noAction = (ei.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;
            if (!multi && !noAction && action != EditorInfo.IME_ACTION_NONE
                    && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
                ic.performEditorAction(action);
                return;
            }
        }
        sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER);
    }

    /** Быстрая вставка (тап по плашке сверху). */
    void insertText(String text) {
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) ic.commitText(text, 1);
    }

    /** Долгое нажатие по плашке: вставить как скан (очистить поле, вставить, Enter). */
    void deliverAsScan(String text) {
        deliver(text, prefs.get(Prefs.ENTER));
    }

    /** Вставка кода в поле: при необходимости очистить поле, вставить, нажать Enter. */
    boolean deliver(String code, boolean enter) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            Log.w(TAG, "deliver: no input field");
            return false;
        }
        EditorInfo ei = getCurrentInputEditorInfo();
        boolean multiLine = ei != null && (ei.inputType & InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0;
        int before = 0, after = 0;
        if (prefs.get(Prefs.CLEAR) && !multiLine) {
            CharSequence b = ic.getTextBeforeCursor(2000, 0);
            CharSequence a = ic.getTextAfterCursor(2000, 0);
            before = b == null ? 0 : b.length();
            after = a == null ? 0 : a.length();
        }
        ic.beginBatchEdit();
        if (before > 0 || after > 0) ic.deleteSurroundingText(before, after);
        ic.commitText(code, 1);
        ic.endBatchEdit();
        if (enter) main.postDelayed(() -> {
            if (getCurrentInputConnection() != null) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER);
        }, 80);
        Log.i(TAG, "delivered: " + code + (enter ? " +Enter" : ""));
        return true;
    }

    // ================= Кнопки-ссылки =================

    /**
     * Открывает сохранённую ссылку в Chrome. У каждой кнопки своя вкладка:
     * Chrome заменяет вкладку, открытую этой же кнопкой раньше, поэтому вкладки не копятся.
     */
    void openLink(int n) {
        String url = prefs.linkUrl(n);
        if (url.isEmpty()) {
            toast("Кнопка «" + prefs.linkName(n) + "» пустая. Скопируйте адрес страницы в Chrome и зажмите эту кнопку");
            return;
        }
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        i.addCategory(Intent.CATEGORY_BROWSABLE);
        i.putExtra(Browser.EXTRA_APPLICATION_ID, getPackageName() + ".link" + n);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        i.setPackage("com.android.chrome");
        String via = "chrome";
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            i.setPackage(null);
            via = "default";
            try {
                startActivity(i);
            } catch (ActivityNotFoundException e2) {
                Log.w(TAG, "link: no browser for " + url);
                toast("Не найден браузер для ссылки");
                return;
            }
        } catch (Exception e) {
            Log.w(TAG, "link failed: " + e);
            toast("Не удалось открыть ссылку");
            return;
        }
        Log.i(TAG, "link opened: " + n + " " + url + " via " + via);
    }

    /** Долгое нажатие на кнопку-ссылку: запомнить скопированный адрес. */
    void saveLinkFromClipboard(int n) {
        String text = null;
        try {
            ClipData clip = clipboard != null ? clipboard.getPrimaryClip() : null;
            if (clip != null && clip.getItemCount() > 0) {
                CharSequence t = clip.getItemAt(0).coerceToText(this);
                if (t != null) text = t.toString().trim();
            }
        } catch (Exception ignored) {
        }
        String url = normalizeUrl(text);
        if (url == null) {
            toast("Сначала скопируйте адрес страницы в Chrome (нажать на адресную строку → копировать), потом зажмите кнопку");
            return;
        }
        prefs.setLink(n, prefs.linkName(n), url);
        if (kb != null) kb.refreshLinks();
        toast("Кнопка «" + prefs.linkName(n) + "» → " + url);
        Log.i(TAG, "link saved: " + n + " " + url);
    }

    static String normalizeUrl(String text) {
        if (text == null) return null;
        String t = text.trim();
        if (t.isEmpty() || t.contains(" ") || t.contains("\n")) return null;
        if (t.startsWith("http://") || t.startsWith("https://")) return t;
        if (t.matches("^[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(/.*)?$")) return "https://" + t;
        return null;
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    // ================= Сканер =================

    void toggleScanner() {
        if (useFullScreenScanner) {
            openScanActivity();
            return;
        }
        if (kb != null && kb.isScannerShown()) closeScanner();
        else openScanner();
    }

    void openScanner() {
        scannerWanted = true;
        if (kb == null) return;
        if (scanner != null && scanner.isRunning() && kb.isScannerShown()) return;
        kb.showScanner();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            kb.setScanStatus("", KeyboardView.STATUS_INFO);
            kb.showScanError("Нет разрешения на камеру", "Разрешить", () -> openApp(true));
            return;
        }
        if (scanner != null && scanner.isRunning()) return;
        kb.setScanStatus("Включаю камеру…", KeyboardView.STATUS_INFO);
        cameraStarted = false;
        sessionCount = 0;
        life.resume();
        scanner = new ScannerController(this, life, kb.preview(), prefs, this);
        scanner.start();
        main.removeCallbacks(cameraWatchdog);
        main.postDelayed(cameraWatchdog, 7000);
    }

    void closeScanner() {
        scannerWanted = false;
        stopCamera();
        if (kb == null) return;
        if (KeyboardView.isNumberField(getCurrentInputEditorInfo())) kb.showKeys();
        else kb.showLetters();
    }

    /** Одиночный режим: после скана — сразу крупные цифры для веса. */
    private void finishSingleScan() {
        scannerWanted = false;
        stopCamera();
        if (kb != null) {
            kb.showNumpad();
            Log.i(TAG, "numpad shown after single scan");
        }
    }

    private void stopCamera() {
        main.removeCallbacks(cameraWatchdog);
        if (scanner != null) {
            scanner.stop();
            scanner = null;
        }
        life.pause();
        if (kb != null) kb.setTorch(false);
    }

    private void onCameraSlow() {
        if (scanner == null || cameraStarted || kb == null) return;
        Log.w(TAG, "camera did not start in time");
        kb.showScanError("Камера в клавиатуре не включилась", "Сканер на весь экран", this::switchToFullScreen);
    }

    private void switchToFullScreen() {
        useFullScreenScanner = true;
        scannerWanted = false;
        stopCamera();
        if (kb != null) kb.showKeys();
        openScanActivity();
    }

    void openScanActivity() {
        stopCamera();
        Intent i = new Intent(this, ScanActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        startActivity(i);
    }

    boolean toggleTorch() {
        return scanner != null && scanner.toggleTorch();
    }

    float toggleZoom() {
        return scanner != null ? scanner.toggleZoom() : 1f;
    }

    void focusAt(float x, float y) {
        if (scanner != null) scanner.focusAt(x, y);
    }

    @Override
    public void onScanAccepted(String code, int count) {
        acceptCode(code, true);
    }

    private void acceptCode(String code, boolean beep) {
        if (beep) feedback.ok();
        history.add(code, true);
        boolean ok = deliver(code, prefs.get(Prefs.ENTER));
        if (ok) sessionCount++;
        if (kb != null) {
            kb.refreshChips(history.items());
            kb.flash(true);
            if (ok) kb.setScanStatus("✓ " + code + "   · " + sessionCount, KeyboardView.STATUS_OK);
            else kb.setScanStatus("Нет поля ввода — код в списке сверху", KeyboardView.STATUS_WARN);
        }
        if (beep && !prefs.get(Prefs.SERIES) && kb != null && kb.isScannerShown()) {
            main.postDelayed(this::finishSingleScan, 450);
        }
    }

    @Override
    public void onScanDuplicate(String code) {
        feedback.dup();
        if (kb != null) {
            kb.flash(false);
            kb.setScanStatus("Уже добавлен: " + code, KeyboardView.STATUS_WARN);
        }
    }

    @Override
    public void onCameraStarted(boolean hasTorch) {
        cameraStarted = true;
        main.removeCallbacks(cameraWatchdog);
        if (kb != null) {
            kb.hideScanError();
            kb.setTorchAvailable(hasTorch);
            kb.setScanStatus("Наведите на штрихкод", KeyboardView.STATUS_INFO);
        }
    }

    @Override
    public void onCameraError(String message, boolean fatal) {
        Log.w(TAG, "camera error: " + message + (fatal ? " (fatal)" : ""));
        if (kb == null) return;
        if (fatal) {
            stopCamera();
            kb.showScanError(message, "Сканер на весь экран", this::switchToFullScreen);
        } else {
            kb.setScanStatus(message, KeyboardView.STATUS_WARN);
        }
    }

    // ================= Буфер обмена =================

    private void readClipboard() {
        try {
            if (clipboard == null || !clipboard.hasPrimaryClip()) return;
            ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return;
            ClipDescription d = clip.getDescription();
            if (d != null && d.getExtras() != null
                    && d.getExtras().getBoolean("android.content.extra.IS_SENSITIVE")) return;
            CharSequence t = clip.getItemAt(0).coerceToText(this);
            if (t == null) return;
            history.add(t.toString(), false);
            if (kb != null) kb.refreshChips(history.items());
        } catch (Exception e) {
            Log.w(TAG, "clipboard: " + e);
        }
    }

    // ================= Прочее =================

    void openApp(boolean askCamera) {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        i.putExtra(MainActivity.EXTRA_ASK_CAMERA, askCamera);
        startActivity(i);
    }

    void showImePicker() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showInputMethodPicker();
    }

    /** Команды для автоматической проверки в эмуляторе. Принимаются только от adb (нужно право DUMP). */
    private void registerDebug() {
        debugReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                handleDebug(i);
            }
        };
        IntentFilter f = new IntentFilter(DEBUG_ACTION);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(debugReceiver, f, "android.permission.DUMP", null, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(debugReceiver, f, "android.permission.DUMP", null);
            }
        } catch (Exception e) {
            Log.w(TAG, "debug receiver: " + e);
            debugReceiver = null;
        }
    }

    private void handleDebug(Intent i) {
        String cmd = i.getStringExtra("cmd");
        if (cmd == null) return;
        Log.i(TAG, "debug cmd: " + cmd);
        switch (cmd) {
            case "inject":
                String code = i.getStringExtra("code");
                if (code != null) acceptCode(code, true);
                break;
            case "scan_open":
                openScanner();
                break;
            case "scan_close":
                closeScanner();
                break;
            case "series":
                prefs.set(Prefs.SERIES, i.getBooleanExtra("on", true));
                break;
            case "set_link":
                prefs.setLink(i.getIntExtra("n", 1), i.getStringExtra("name"), i.getStringExtra("url"));
                if (kb != null) kb.refreshLinks();
                break;
            case "link":
                openLink(i.getIntExtra("n", 1));
                break;
            case "lang":
                if (kb != null) kb.cycleLang();
                break;
            case "decode_test":
                decodeSelfTest();
                break;
            default:
                break;
        }
    }

    private void decodeSelfTest() {
        try (InputStream in = getAssets().open("selftest.png")) {
            Bitmap bmp = BitmapFactory.decodeStream(in);
            final BarcodeScanner s = BarcodeScanning.getClient(ScannerController.options(false));
            s.process(InputImage.fromBitmap(bmp, 0))
                    .addOnSuccessListener(list -> {
                        if (list.isEmpty()) {
                            Log.w(TAG, "selftest decoded: NONE");
                            return;
                        }
                        Barcode b = list.get(0);
                        Log.i(TAG, "selftest decoded: " + b.getRawValue() + " format=" + b.getFormat());
                        acceptCode(b.getRawValue(), true);
                    })
                    .addOnFailureListener(e -> Log.e(TAG, "selftest failed", e))
                    .addOnCompleteListener(t -> s.close());
        } catch (Exception e) {
            Log.e(TAG, "selftest error", e);
        }
    }
}
