// BONUS-PartA
package org.inmoscenecolors.phone;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends Activity {
    private static final int PORT = 8080;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private final AtomicBoolean decoding = new AtomicBoolean();
    private ImageView display;
    private TextView status;
    private MirrorReceiver receiver;
    private int session;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        display = new ImageView(this);
        display.setScaleType(ImageView.ScaleType.FIT_CENTER);
        root.addView(display, new FrameLayout.LayoutParams(-1, -1));
        status = new TextView(this);
        status.setGravity(Gravity.CENTER);
        status.setTextColor(Color.WHITE);
        status.setBackgroundColor(Color.BLACK);
        status.setPadding(16, 16, 16, 16);
        root.addView(status, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        setContentView(root);
    }

    @Override protected void onStart() {
        super.onStart();
        int activeSession = ++session;
        showStatus("Starting mirror…");
        receiver = new MirrorReceiver(PORT, new MirrorReceiver.Listener() {
            @Override public void onFrame(byte[] jpeg) {
                if (!decoding.compareAndSet(false, true)) return;
                decoder.execute(() -> {
                    Bitmap frame = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
                    ui.post(() -> {
                        try {
                            if (frame == null) return;
                            if (session != activeSession) {
                                frame.recycle();
                                return;
                            }
                            display.setImageBitmap(frame);
                            status.setVisibility(TextView.GONE);
                        } finally {
                            decoding.set(false);
                        }
                    });
                });
            }

            @Override public void onStatus(String message) {
                ui.post(() -> {
                    if (session == activeSession) showStatus(message);
                });
            }
        });
        receiver.start();
    }

    private void showStatus(String message) {
        display.setImageDrawable(null);
        status.setText(message + "\n" + address());
        status.setVisibility(TextView.VISIBLE);
    }

    @SuppressWarnings("deprecation")
    private String address() {
        WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        int ip = wifi == null || wifi.getConnectionInfo() == null ? 0 : wifi.getConnectionInfo().getIpAddress();
        if (ip == 0) return "Connect the phone to the demo Wi-Fi";
        return String.format(Locale.ROOT, "ws://%d.%d.%d.%d:%d/ingest",
                ip & 255, ip >>> 8 & 255, ip >>> 16 & 255, ip >>> 24 & 255, PORT);
    }

    @Override protected void onStop() {
        ++session;
        MirrorReceiver previous = receiver;
        receiver = null;
        if (previous != null) {
            try {
                previous.stop(250);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
            }
        }
        super.onStop();
    }

    @Override protected void onDestroy() {
        decoder.shutdown();
        super.onDestroy();
    }
}
