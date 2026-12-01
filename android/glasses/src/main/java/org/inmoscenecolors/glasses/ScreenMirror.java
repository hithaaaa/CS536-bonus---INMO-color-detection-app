// BONUS-PartA
package org.inmoscenecolors.glasses;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.util.Log;
import android.view.PixelCopy;
import android.view.View;
import android.view.Window;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;

/** Capture the rendered app window, including the TextureView camera preview and controls. */
final class ScreenMirror {
    interface StatusListener {
        void onStatus(String status);
    }

    private static final int FRAME_INTERVAL_MS = 125;
    private static final int MAX_WIDTH = 640;
    private final Window window;
    private final View content;
    private final Handler ui;
    private final StatusListener status;
    private final ExecutorService encoder = Executors.newSingleThreadExecutor();
    private WebSocketClient socket;
    private URI address;
    private boolean busy;
    private final Runnable capture = this::captureFrame;
    private final Runnable reconnect = this::connect;

    ScreenMirror(Window window, View content, Handler ui, StatusListener status) {
        this.window = window;
        this.content = content;
        this.ui = ui;
        this.status = status;
    }

    void start(URI address) {
        stop();
        this.address = address;
        connect();
    }

    void stop() {
        address = null;
        ui.removeCallbacks(capture);
        ui.removeCallbacks(reconnect);
        if (socket != null) {
            WebSocketClient previous = socket;
            socket = null;
            previous.close();
        }
    }

    void close() {
        stop();
        encoder.shutdown();
    }

    private void connect() {
        if (address == null) return;
        status.onStatus("Connecting to phone…");
        socket = new WebSocketClient(address) {
            @Override public void onOpen(ServerHandshake handshake) {
                ui.post(() -> {
                    if (socket != this) return;
                    status.onStatus("Mirroring to phone");
                    ui.post(capture);
                });
            }

            @Override public void onMessage(String message) {
                // Viewer input is handled on the glasses.
            }

            @Override public void onClose(int code, String reason, boolean remote) {
                retry(this);
            }

            @Override public void onError(Exception error) {
                retry(this);
            }
        };
        socket.setConnectionLostTimeout(15);
        socket.connect();
    }

    private void retry(WebSocketClient disconnected) {
        ui.post(() -> {
            if (socket != disconnected) return;
            socket = null;
            disconnected.close();
            ui.removeCallbacks(capture);
            status.onStatus("Phone disconnected. Retrying…");
            ui.postDelayed(reconnect, 2000);
        });
    }

    private void captureFrame() {
        WebSocketClient target = socket;
        if (target == null || !target.isOpen()) return;
        ui.postDelayed(capture, FRAME_INTERVAL_MS);
        int width = content.getWidth();
        int height = content.getHeight();
        if (busy || target.hasBufferedData() || width == 0 || height == 0) return;

        int[] location = new int[2];
        content.getLocationInWindow(location);
        Rect bounds = new Rect(location[0], location[1], location[0] + width, location[1] + height);
        int outputWidth = Math.min(width, MAX_WIDTH);
        Bitmap frame = Bitmap.createBitmap(outputWidth, Math.max(1, height * outputWidth / width),
                Bitmap.Config.ARGB_8888);
        busy = true;
        try {
            PixelCopy.request(window, bounds, frame, result -> {
                if (result != PixelCopy.SUCCESS || socket != target) {
                    frame.recycle();
                    busy = false;
                    return;
                }
                encoder.execute(() -> encodeAndSend(frame, target));
            }, ui);
        } catch (IllegalArgumentException error) {
            // A window may briefly lose its backing surface during startup or pause.
            frame.recycle();
            busy = false;
        }
    }

    private void encodeAndSend(Bitmap frame, WebSocketClient target) {
        try {
            ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
            if (frame.compress(Bitmap.CompressFormat.JPEG, 75, jpeg)
                    && target.isOpen() && !target.hasBufferedData()) {
                target.send(jpeg.toByteArray());
            }
        } catch (RuntimeException error) {
            Log.d("ScreenMirror", "Frame interrupted", error);
        } finally {
            frame.recycle();
            ui.post(() -> busy = false);
        }
    }
}
