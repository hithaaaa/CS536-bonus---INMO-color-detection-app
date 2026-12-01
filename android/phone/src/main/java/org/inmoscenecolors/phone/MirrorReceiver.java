// BONUS-PartA
package org.inmoscenecolors.phone;

import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicReference;
import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;

final class MirrorReceiver extends WebSocketServer {
    interface Listener {
        void onFrame(byte[] jpeg);
        void onStatus(String status);
    }

    private static final int MAX_FRAME_BYTES = 4 * 1024 * 1024;
    private final Listener listener;
    private final AtomicReference<WebSocket> sender = new AtomicReference<>();

    MirrorReceiver(int port, Listener listener) {
        super(new InetSocketAddress(port), 1);
        this.listener = listener;
        setReuseAddr(true);
        setConnectionLostTimeout(15);
    }

    @Override public void onStart() {
        listener.onStatus("Waiting for glasses");
    }

    @Override public void onOpen(WebSocket peer, ClientHandshake handshake) {
        if (!"/ingest".equals(handshake.getResourceDescriptor())) {
            peer.close(1008, "Use /ingest");
        } else if (!sender.compareAndSet(null, peer)) {
            peer.close(1013, "Glasses already connected");
        } else {
            listener.onStatus("Waiting for glasses screen");
        }
    }

    @Override public void onMessage(WebSocket peer, ByteBuffer data) {
        if (peer != sender.get()) return;
        int size = data.remaining();
        int start = data.position();
        if (size < 4 || size > MAX_FRAME_BYTES || data.get(start) != (byte) 0xff
                || data.get(start + 1) != (byte) 0xd8 || data.get(start + size - 2) != (byte) 0xff
                || data.get(start + size - 1) != (byte) 0xd9) return;
        byte[] jpeg = new byte[size];
        data.get(jpeg);
        listener.onFrame(jpeg);
    }

    @Override public void onMessage(WebSocket peer, String message) {}

    @Override public void onClose(WebSocket peer, int code, String reason, boolean remote) {
        if (sender.compareAndSet(peer, null)) listener.onStatus("Glasses disconnected. Waiting to reconnect…");
    }

    @Override public void onError(WebSocket peer, Exception error) {
        if (peer == null) listener.onStatus("Mirror connection error: " + error.getMessage());
    }
}
