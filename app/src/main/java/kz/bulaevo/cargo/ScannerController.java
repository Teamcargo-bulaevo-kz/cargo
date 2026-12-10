package kz.bulaevo.cargo;

import android.content.Context;
import android.graphics.Rect;
import android.media.Image;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;

import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.CameraState;
import androidx.camera.core.ExperimentalGetImage;
import androidx.camera.core.FocusMeteringAction;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.MeteringPoint;
import androidx.camera.core.Preview;
import androidx.camera.core.ZoomState;
import androidx.camera.core.resolutionselector.AspectRatioStrategy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.LifecycleOwner;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.vision.barcode.BarcodeScanner;
import com.google.mlkit.vision.barcode.BarcodeScannerOptions;
import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Камера + распознавание штрихкодов (ML Kit, работает без интернета). */
final class ScannerController {

    interface Listener {
        void onScanAccepted(String code, int count);

        void onScanDuplicate(String code);

        void onCameraStarted(boolean hasTorch);

        void onCameraError(String message, boolean fatal);
    }

    private static final String TAG = CargoKeyboard.TAG;

    private final Context ctx;
    private final LifecycleOwner owner;
    private final PreviewView preview;
    private final Prefs prefs;
    private final Listener listener;
    private final Executor main;
    private final ScanFilter filter = new ScanFilter();

    private ProcessCameraProvider provider;
    private Camera camera;
    private BarcodeScanner scanner;
    private ExecutorService exec;
    private boolean running;
    private boolean startedReported;
    private boolean torch;
    private float zoom = 1f;

    ScannerController(Context ctx, LifecycleOwner owner, PreviewView preview, Prefs prefs, Listener listener) {
        this.ctx = ctx;
        this.owner = owner;
        this.preview = preview;
        this.prefs = prefs;
        this.listener = listener;
        this.main = ContextCompat.getMainExecutor(ctx);
    }

    static BarcodeScannerOptions options(boolean qr) {
        BarcodeScannerOptions.Builder b = new BarcodeScannerOptions.Builder();
        if (qr) {
            b.setBarcodeFormats(Barcode.FORMAT_CODE_128, Barcode.FORMAT_CODE_39, Barcode.FORMAT_CODE_93,
                    Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E,
                    Barcode.FORMAT_ITF, Barcode.FORMAT_CODABAR, Barcode.FORMAT_QR_CODE, Barcode.FORMAT_DATA_MATRIX);
        } else {
            // Без QR: на китайских этикетках QR обычно рекламный, а трек-номер — линейный штрихкод
            b.setBarcodeFormats(Barcode.FORMAT_CODE_128, Barcode.FORMAT_CODE_39, Barcode.FORMAT_CODE_93,
                    Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E,
                    Barcode.FORMAT_ITF, Barcode.FORMAT_CODABAR);
        }
        return b.build();
    }

    boolean isRunning() {
        return running;
    }

    int count() {
        return filter.acceptedCount();
    }

    void start() {
        if (running) return;
        running = true;
        startedReported = false;
        scanner = BarcodeScanning.getClient(options(prefs.get(Prefs.QR)));
        exec = Executors.newSingleThreadExecutor();
        final ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(ctx);
        future.addListener(() -> {
            if (!running) return;
            try {
                provider = future.get();
                bind();
            } catch (Exception e) {
                Log.e(TAG, "camera provider failed", e);
                listener.onCameraError("Камера недоступна: " + e.getMessage(), true);
            }
        }, main);
    }

    private void bind() {
        provider.unbindAll();
        ResolutionSelector rs = new ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(new ResolutionStrategy(new Size(1920, 1080),
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                .build();
        Preview pv = new Preview.Builder()
                .setResolutionSelector(new ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
                        .build())
                .build();
        pv.setSurfaceProvider(preview.getSurfaceProvider());
        ImageAnalysis ia = new ImageAnalysis.Builder()
                .setResolutionSelector(rs)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build();
        ia.setAnalyzer(exec, this::analyze);
        try {
            camera = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, pv, ia);
        } catch (Exception e) {
            Log.e(TAG, "bind failed", e);
            listener.onCameraError("Не удалось включить камеру: " + e.getMessage(), true);
            return;
        }
        final Camera cam = camera;
        cam.getCameraInfo().getCameraState().observe(owner, state -> {
            if (!running || cam != camera) return;
            CameraState.StateError err = state.getError();
            if (err != null) {
                Log.w(TAG, "camera state error " + err.getCode() + " type=" + state.getType());
                listener.onCameraError(describe(err.getCode()), err.getType() == CameraState.ErrorType.CRITICAL);
            } else if (state.getType() == CameraState.Type.OPEN && !startedReported) {
                startedReported = true;
                Log.i(TAG, "camera started");
                applyZoom();
                listener.onCameraStarted(cam.getCameraInfo().hasFlashUnit());
            }
        });
    }

    private static String describe(int code) {
        switch (code) {
            case CameraState.ERROR_CAMERA_DISABLED:
                return "Система не даёт камеру клавиатуре";
            case CameraState.ERROR_CAMERA_IN_USE:
            case CameraState.ERROR_MAX_CAMERAS_IN_USE:
                return "Камера занята другим приложением";
            case CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED:
                return "Камера недоступна в режиме «Не беспокоить»";
            default:
                return "Ошибка камеры (" + code + ")";
        }
    }

    @ExperimentalGetImage
    private void analyze(ImageProxy proxy) {
        Image img = proxy.getImage();
        BarcodeScanner s = scanner;
        if (img == null || s == null || !running) {
            proxy.close();
            return;
        }
        int rot = proxy.getImageInfo().getRotationDegrees();
        final int w = rot % 180 == 0 ? proxy.getWidth() : proxy.getHeight();
        final int h = rot % 180 == 0 ? proxy.getHeight() : proxy.getWidth();
        try {
            s.process(InputImage.fromMediaImage(img, rot))
                    .addOnSuccessListener(main, codes -> handle(codes, w, h))
                    .addOnCompleteListener(main, t -> proxy.close());
        } catch (Exception e) {
            proxy.close();
        }
    }

    private void handle(List<Barcode> codes, int w, int h) {
        if (!running || codes == null) return;
        List<ScanFilter.Cand> cands = new ArrayList<>();
        for (Barcode b : codes) {
            String v = b.getRawValue();
            if (v == null) continue;
            Rect r = b.getBoundingBox();
            float cx = r != null ? r.exactCenterX() : w / 2f;
            float cy = r != null ? r.exactCenterY() : h / 2f;
            cands.add(new ScanFilter.Cand(v, cx, cy));
        }
        ScanFilter.Cand pick = ScanFilter.pick(cands, w, h, preview.getWidth(), preview.getHeight());
        ScanFilter.Result res = filter.offer(pick, SystemClock.elapsedRealtime());
        if (res.type == ScanFilter.Type.ACCEPT) {
            listener.onScanAccepted(res.value, filter.acceptedCount());
        } else if (res.type == ScanFilter.Type.DUPLICATE) {
            listener.onScanDuplicate(res.value);
        }
    }

    boolean toggleTorch() {
        if (camera == null) return false;
        torch = !torch;
        camera.getCameraControl().enableTorch(torch);
        return torch;
    }

    float toggleZoom() {
        zoom = zoom > 1.5f ? 1f : 2f;
        applyZoom();
        return zoom;
    }

    private void applyZoom() {
        if (camera == null) return;
        ZoomState zs = camera.getCameraInfo().getZoomState().getValue();
        float max = zs != null ? zs.getMaxZoomRatio() : 1f;
        camera.getCameraControl().setZoomRatio(Math.max(1f, Math.min(zoom, max)));
    }

    void focusAt(float x, float y) {
        if (camera == null) return;
        try {
            MeteringPoint p = preview.getMeteringPointFactory().createPoint(x, y);
            camera.getCameraControl().startFocusAndMetering(
                    new FocusMeteringAction.Builder(p).setAutoCancelDuration(3, TimeUnit.SECONDS).build());
        } catch (Exception ignored) {
        }
    }

    void stop() {
        running = false;
        torch = false;
        try {
            if (provider != null) provider.unbindAll();
        } catch (Exception ignored) {
        }
        camera = null;
        if (exec != null) {
            exec.shutdown();
            exec = null;
        }
        if (scanner != null) {
            scanner.close();
            scanner = null;
        }
    }
}
