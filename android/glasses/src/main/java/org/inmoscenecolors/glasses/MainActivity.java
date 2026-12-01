// Bonus-PartB
// BONUS-PartA: starts and stops the app-window stream.
package org.inmoscenecolors.glasses;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.IOException;
import java.net.URI;
import java.util.Comparator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

@SuppressWarnings("deprecation")
public class MainActivity extends Activity implements TextureView.SurfaceTextureListener {
    private static final int CAMERA_PERMISSION = 1;
    private static final int ANALYSIS_INTERVAL_MS = 200;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean analyzing = new AtomicBoolean();
    private final Button[] colors = new Button[ColorDetector.COLOR_COUNT];
    private final ColorDetector.Tone[] displayed = new ColorDetector.Tone[ColorDetector.COLOR_COUNT];
    private TextureView preview;
    private RegionOverlay overlay;
    private EditText address;
    private TextView status;
    private Button toggle;
    private ScreenMirror mirror;
    private Camera camera;
    private boolean resumed, streaming, autoStart, outlines;
    private int width, height;
    private long lastAnalysis;
    private ColorDetector.Tone selected;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        outlines = getIntent().getBooleanExtra("outlines", true);
        autoStart = getIntent().getBooleanExtra("autostart", false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        FrameLayout scene = new FrameLayout(this);
        preview = new TextureView(this);
        overlay = new RegionOverlay();
        scene.addView(preview);
        scene.addView(overlay);
        root.addView(scene, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout bar = new LinearLayout(this);
        for (int i = 0; i < colors.length; i++) {
            int index = i;
            Button swatch = new Button(this);
            swatch.setText("—");
            swatch.setTextSize(12);
            swatch.setIncludeFontPadding(false);
            swatch.setMinWidth(0);
            swatch.setMinimumWidth(0);
            swatch.setPadding(2, 2, 2, 2);
            swatch.setFocusable(true);
            swatch.setEnabled(false);
            swatch.setOnClickListener(view -> {
                selected = displayed[index];
                lastAnalysis = 0;
                overlay.update(null, null, null);
                renderPalette(displayed);
            });
            colors[i] = swatch;
            bar.addView(swatch, new LinearLayout.LayoutParams(0, dp(42), 1));
        }
        root.addView(bar);

        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        address = new EditText(this);
        address.setSingleLine();
        address.setTextSize(12);
        address.setHint("ws://PHONE_IP:8080/ingest");
        String url = getIntent().getStringExtra("url");
        address.setText(url != null ? url : getPreferences(0).getString("url", ""));
        controls.addView(address, new LinearLayout.LayoutParams(0, dp(40), 1));
        toggle = new Button(this);
        toggle.setText("Start mirror");
        toggle.setOnClickListener(view -> {
            if (streaming) stopMirror();
            else startMirror();
        });
        controls.addView(toggle, new LinearLayout.LayoutParams(-2, dp(40)));
        root.addView(controls);

        status = new TextView(this);
        status.setText("Waiting for camera");
        root.addView(status);
        mirror = new ScreenMirror(getWindow(), root, ui, status::setText);
        preview.setSurfaceTextureListener(this);
        setContentView(root);
        toggle.requestFocus();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION);
        }
    }

    private void startMirror() {
        if (camera == null) {
            status.setText("Waiting for camera permission or preview");
            return;
        }
        URI uri;
        try {
            uri = URI.create(address.getText().toString().trim());
            if (!"ws".equals(uri.getScheme()) || uri.getHost() == null
                    || !"/ingest".equals(uri.getRawPath()) || uri.getRawQuery() != null) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException error) {
            status.setText("Enter ws://PHONE_IP:8080/ingest");
            return;
        }
        getPreferences(0).edit().putString("url", uri.toString()).apply();
        streaming = true;
        address.setEnabled(false);
        toggle.setText("Stop mirror");
        mirror.start(uri);
    }

    private void stopMirror() {
        mirror.stop();
        streaming = false;
        address.setEnabled(true);
        toggle.setText("Start mirror");
        status.setText("Mirror stopped");
    }

    private void openCamera() {
        if (!resumed || camera != null || !preview.isAvailable()
                || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        try {
            camera = Camera.open();
            Camera.Parameters parameters = camera.getParameters();
            Camera.Size size = parameters.getSupportedPreviewSizes().stream()
                    .min(Comparator.comparingInt(s -> Math.abs(s.width - 640) + Math.abs(s.height - 480)))
                    .orElseThrow(IllegalStateException::new);
            width = size.width;
            height = size.height;
            parameters.setPreviewSize(width, height);
            parameters.setPreviewFormat(ImageFormat.NV21);
            if (parameters.getSupportedFocusModes().contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO)) {
                parameters.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO);
            }
            camera.setParameters(parameters);
            camera.setPreviewTexture(preview.getSurfaceTexture());
            camera.setPreviewCallback(this::analyzeFrame);
            camera.startPreview();
            status.setText(outlines ? "Select a swatch to highlight its color" : "Color outlines disabled");
            if (autoStart) {
                autoStart = false;
                startMirror();
            }
        } catch (IOException | RuntimeException error) {
            closeCamera();
            status.setText("Camera unavailable: " + error.getMessage());
        }
    }

    private void analyzeFrame(byte[] data, Camera source) {
        long now = SystemClock.elapsedRealtime();
        if (data == null || now - lastAnalysis < ANALYSIS_INTERVAL_MS
                || !analyzing.compareAndSet(false, true)) return;
        lastAnalysis = now;
        byte[] sample = data.clone();
        int frameWidth = width;
        int frameHeight = height;
        ColorDetector.Tone target = selected;
        boolean detectRegions = outlines && target != null;
        worker.execute(() -> {
            try {
                ColorDetector result = ColorDetector.analyze(sample, frameWidth, frameHeight);
                ColorDetector.Box[] boxes = null;
                if (detectRegions) {
                    try {
                        boxes = result.regions(target);
                    } catch (RuntimeException error) {
                        Log.w("SceneColors", "Optional color outline disabled", error);
                        ui.post(() -> {
                            outlines = false;
                            overlay.update(null, null, null);
                        });
                    }
                }
                ColorDetector.Box[] regions = boxes;
                ui.post(() -> {
                    if (camera != source) return;
                    System.arraycopy(result.palette, 0, displayed, 0, displayed.length);
                    renderPalette(displayed);
                    if (target == selected) overlay.update(result, target, outlines ? regions : null);
                });
            } catch (RuntimeException error) {
                Log.w("SceneColors", "Skipping invalid camera frame", error);
            } finally {
                analyzing.set(false);
            }
        });
    }

    private void renderPalette(ColorDetector.Tone[] palette) {
        int selectedIndex = -1;
        int bestDistance = Integer.MAX_VALUE;
        for (int i = 0; i < palette.length && selected != null; i++) {
            ColorDetector.Tone tone = palette[i];
            if (tone == null) continue;
            int distance = selected.distanceSquared(tone.red, tone.green, tone.blue);
            if (distance < bestDistance) {
                bestDistance = distance;
                selectedIndex = i;
            }
        }
        for (int i = 0; i < colors.length; i++) {
            Button button = colors[i];
            ColorDetector.Tone tone = palette[i];
            button.setEnabled(tone != null);
            button.setSelected(i == selectedIndex && bestDistance <= 4900);
            if (tone == null) {
                button.setTag(null);
                button.setText("—");
                button.setBackgroundTintList(null);
                button.setTextColor(Color.WHITE);
                button.setBackgroundColor(Color.DKGRAY);
                continue;
            }
            int fill = Color.rgb(tone.red, tone.green, tone.blue);
            int text = 299 * tone.red + 587 * tone.green + 114 * tone.blue > 150000
                    ? Color.BLACK : Color.WHITE;
            String label = tone.hex + "\n" + tone.percent + "%";
            if (!label.contentEquals(button.getText())) button.setText(label);
            if (button.getTag() == null || !button.getTag().equals(fill)) {
                button.setTag(fill);
                button.setBackgroundTintList(null);
                StateListDrawable background = new StateListDrawable();
                background.addState(new int[]{android.R.attr.state_focused}, swatch(fill, Color.CYAN, 3));
                background.addState(new int[]{android.R.attr.state_selected}, swatch(fill, text, 2));
                background.addState(new int[0], swatch(fill, Color.BLACK, 1));
                button.setBackground(background);
                button.setTextColor(text);
            }
        }
    }

    private GradientDrawable swatch(int fill, int border, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setStroke(dp(stroke), border);
        return drawable;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void closeCamera() {
        if (camera == null) return;
        camera.setPreviewCallback(null);
        camera.release();
        camera = null;
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        openCamera();
    }

    @Override protected void onPause() {
        resumed = false;
        if (streaming) {
            autoStart = true;
            stopMirror();
        }
        closeCamera();
        super.onPause();
    }

    @Override protected void onDestroy() {
        mirror.close();
        worker.shutdown();
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == CAMERA_PERMISSION) openCamera();
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
        openCamera();
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
        closeCamera();
        return true;
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {}

    @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {}

    private final class RegionOverlay extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private ColorDetector frame;
        private ColorDetector.Tone target;
        private ColorDetector.Box[] boxes;

        RegionOverlay() {
            super(MainActivity.this);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
        }

        void update(ColorDetector frame, ColorDetector.Tone target, ColorDetector.Box[] boxes) {
            this.frame = frame;
            this.target = target;
            this.boxes = boxes;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            if (boxes == null || boxes.length == 0) return;
            float sx = (float) getWidth() / frame.width;
            float sy = (float) getHeight() / frame.height;
            for (ColorDetector.Box box : boxes) {
                paint.setColor(Color.WHITE);
                paint.setStrokeWidth(dp(4));
                canvas.drawRect(box.left * sx, box.top * sy, box.right * sx, box.bottom * sy, paint);
                paint.setColor(Color.rgb(target.red, target.green, target.blue));
                paint.setStrokeWidth(dp(2));
                canvas.drawRect(box.left * sx, box.top * sy, box.right * sx, box.bottom * sy, paint);
            }
        }
    }
}
