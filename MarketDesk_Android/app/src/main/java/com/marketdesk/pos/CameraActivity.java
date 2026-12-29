package com.marketdesk.pos;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.FocusMeteringAction;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.HybridBinarizer;
import java.io.File;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CameraActivity extends AppCompatActivity {
    private final ExecutorService analysisThread = Executors.newSingleThreadExecutor();
    private final AtomicBoolean completed = new AtomicBoolean();
    private PreviewView preview;
    private Camera camera;
    private ImageCapture capture;
    private TextView title;
    private MaterialButton action;
    private boolean scan;
    private boolean membership;
    private boolean windowsPairing;
    private boolean torch;
    private long lastFrame;
    private byte[] lumaPixels = new byte[0];
    private byte[] lumaRow = new byte[0];
    private byte[] rotatedPixels = new byte[0];
    private final MultiFormatReader reader = new MultiFormatReader();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        scan = getIntent().getBooleanExtra("scan", false);
        membership = getIntent().getBooleanExtra("membership", false);
        windowsPairing = getIntent().getBooleanExtra("windowsPairing", false);
        if (scan && getIntent().getBooleanExtra("sound", true)) ScanFeedback.preload(this);
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.BLACK);
        preview = new PreviewView(this);
        preview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        frame.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        if (scan) frame.addView(new ScannerFrame(this), new FrameLayout.LayoutParams(-1, -1));
        LinearLayout controls = new LinearLayout(this);
        controls.setPadding(dp(20), dp(12), dp(20), dp(12));
        controls.setOrientation(LinearLayout.VERTICAL);
        frame.addView(controls, new FrameLayout.LayoutParams(-1, -1));
        ViewCompat.setOnApplyWindowInsetsListener(controls, (view, insets) -> {
            var bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPadding(bars.left + dp(20), bars.top + dp(12), bars.right + dp(20), bars.bottom + dp(18));
            return insets;
        });
        LinearLayout top = bar();
        top.addView(button("Back", () -> finish()));
        title = new TextView(this);
        title.setText(t(cameraTitle()));
        title.setTextColor(Color.WHITE);
        title.setTextSize(21);
        title.setGravity(Gravity.CENTER);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        MaterialButton flash = button("Flash", () -> {
            if (camera != null && camera.getCameraInfo().hasFlashUnit()) {
                torch = !torch;
                camera.getCameraControl().enableTorch(torch);
                title.setText(t(torch ? "Flashlight on" : cameraTitle()));
            } else title.setText(t("Flash unavailable"));
        });
        top.addView(flash);
        controls.addView(top);
        controls.addView(new android.view.View(this), new LinearLayout.LayoutParams(1, 0, 1));
        LinearLayout bottom = bar();
        bottom.setGravity(Gravity.CENTER);
        action = scan ? button("Manual entry", this::manual) : button("Take Photo", this::takePhoto);
        if (windowsPairing) action.setVisibility(android.view.View.GONE);
        if (!scan) action.setEnabled(false);
        bottom.addView(action);
        controls.addView(bottom, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, -2));
        preview.setOnTouchListener((view, event) -> {
            if (event.getAction() == android.view.MotionEvent.ACTION_UP) {
                view.performClick();
                if (camera != null) camera.getCameraControl().startFocusAndMetering(new FocusMeteringAction.Builder(
                        preview.getMeteringPointFactory().createPoint(event.getX(), event.getY())).build());
                return true;
            }
            return true;
        });
        setContentView(frame);
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera();
        else requestPermissions(new String[]{Manifest.permission.CAMERA}, 100);
    }

    @Override public void onRequestPermissionsResult(int request, @NonNull String[] permissions, @NonNull int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == 100 && grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) startCamera();
        else title.setText(t("Camera permission is off"));
    }

    private LinearLayout bar() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private String t(String label) { return Labels.get(getIntent().getStringExtra("language") == null ? "en" : getIntent().getStringExtra("language"), label); }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private MaterialButton button(String label, Runnable click) {
        MaterialButton button = new MaterialButton(this);
        button.setText(t(label));
        button.setAllCaps(false);
        button.setCornerRadius(dp(18));
        button.setOnClickListener(v -> click.run());
        return button;
    }

    private String cameraTitle() {
        if (windowsPairing) return "Scan pairing QR";
        if (membership) return "Scan Customer Card";
        return scan ? "Scan Barcode" : "Camera";
    }

    private void startCamera() {
        EnumMap<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, membership || windowsPairing ? java.util.Collections.singletonList(BarcodeFormat.QR_CODE) : Arrays.asList(BarcodeFormat.CODE_128, BarcodeFormat.EAN_13,
                BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.QR_CODE));
        hints.put(DecodeHintType.TRY_HARDER, true);
        reader.setHints(hints);
        var future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                if (isFinishing() || isDestroyed()) return;
                ProcessCameraProvider provider = future.get();
                Preview surface = new Preview.Builder().build();
                surface.setSurfaceProvider(preview.getSurfaceProvider());
                if (scan) {
                    ImageAnalysis analyzer = new ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();
                    analyzer.setAnalyzer(analysisThread, this::analyze);
                    camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, surface, analyzer);
                } else {
                    capture = new ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build();
                    camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, surface, capture);
                    action.setEnabled(true);
                }
            } catch (Exception error) { title.setText(t("Camera unavailable")); }
        }, ContextCompat.getMainExecutor(this));
    }

    private void analyze(ImageProxy frame) {
        try {
            long time = android.os.SystemClock.elapsedRealtime();
            if (completed.get() || time - lastFrame < 115) return;
            lastFrame = time;
            int width = frame.getWidth(), height = frame.getHeight();
            ImageProxy.PlaneProxy luma = frame.getPlanes()[0];
            ByteBuffer plane = luma.getBuffer();
            if (lumaPixels.length != width * height) lumaPixels = new byte[width * height];
            if (lumaRow.length != luma.getRowStride()) lumaRow = new byte[luma.getRowStride()];
            byte[] bytes = lumaPixels, row = lumaRow;
            for (int y = 0; y < height; y++) {
                plane.position(y * luma.getRowStride());
                int available = Math.min(plane.remaining(), row.length);
                plane.get(row, 0, available);
                for (int x = 0; x < width; x++) bytes[y * width + x] = row[x * luma.getPixelStride()];
            }
            int rotation = frame.getImageInfo().getRotationDegrees();
            if (rotation == 90 || rotation == 270) {
                if (rotatedPixels.length != bytes.length) rotatedPixels = new byte[bytes.length];
                byte[] rotated = rotatedPixels;
                for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                    int index = rotation == 90 ? x * height + height - 1 - y : (width - 1 - x) * height + y;
                    rotated[index] = bytes[y * width + x];
                }
                bytes = rotated;
                int previous = width;
                width = height;
                height = previous;
            }
            PlanarYUVLuminanceSource source = new PlanarYUVLuminanceSource(bytes, width, height, 0, 0, width, height, false);
            String result = reader.decodeWithState(new BinaryBitmap(new HybridBinarizer(source))).getText();
            if ((!membership || result.startsWith(Membership.PREFIX))
                    && (!windowsPairing || result.startsWith(PhoneScanLink.PREFIX))) runOnUiThread(() -> result(result, true));
        } catch (ReaderException | RuntimeException ignored) {
            // The next frame may be sharper or contain a complete label.
        } finally {
            reader.reset();
            frame.close();
        }
    }

    private void manual() {
        EditText field = new EditText(this);
        field.setSingleLine();
        field.setHint(t(membership ? "Customer Card number" : "Barcode number"));
        new MaterialAlertDialogBuilder(this).setTitle(t(membership ? "Customer Card number" : "Enter barcode")).setView(field).setNegativeButton(t("Cancel"), null)
                .setPositiveButton(t("Use barcode"), (dialog, button) -> {
                    String value = field.getText().toString().trim();
                    if (!value.isEmpty())
                        result(membership && !value.startsWith(Membership.PREFIX) ? Membership.PREFIX + value : value, false);
                }).show();
    }

    private void result(String code, boolean scanned) {
        if (isFinishing() || isDestroyed() || !completed.compareAndSet(false, true)) return;
        if (scanned && getIntent().getBooleanExtra("vibrate", true)) preview.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        if (scanned && getIntent().getBooleanExtra("sound", true)) {
            ScanFeedback.play(this, getIntent().getIntExtra("scanTone", ScanFeedback.CHIME));
        }
        setResult(RESULT_OK, new Intent().putExtra("code", code).putExtra("cameraScan", scanned));
        finish();
    }

    private void takePhoto() {
        if (capture == null) return;
        action.setEnabled(false);
        try {
            File file = Artwork.exportFile(this, "capture-" + Store.id() + ".jpg");
            capture.setTargetRotation(preview.getDisplay().getRotation());
            capture.takePicture(new ImageCapture.OutputFileOptions.Builder(file).build(), ContextCompat.getMainExecutor(this),
                    new ImageCapture.OnImageSavedCallback() {
                        @Override public void onImageSaved(@NonNull ImageCapture.OutputFileResults output) {
                            setResult(RESULT_OK, new Intent().setData(FileProvider.getUriForFile(CameraActivity.this,
                                    getPackageName() + ".files", file)).putExtra("temporary", file.getName()));
                            finish();
                        }
                        @Override public void onError(@NonNull ImageCaptureException error) {
                            file.delete();
                            title.setText(t("Capture failed"));
                            action.setEnabled(true);
                        }
                    });
        } catch (Exception error) {
            title.setText(t("Capture failed"));
            action.setEnabled(true);
        }
    }

    @Override protected void onDestroy() {
        analysisThread.shutdown();
        super.onDestroy();
    }
}
