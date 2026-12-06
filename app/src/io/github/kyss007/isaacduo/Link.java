package io.github.kyss007.isaacduo;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Loopback TCP server the Isaac mod connects to. The newest connection wins (a `luamod`
 * reload reconnects before the old socket is collected). When the game process exits the
 * OS closes its socket, which arrives here as end-of-stream.
 */
final class Link {
    static final int PORT = 19832;
    private static final String TAG = "isaacDuo";

    interface Listener {
        void onLines(List<String> lines);
        void onConnected();
        void onDisconnected();
    }

    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private volatile ServerSocket server;
    private volatile Socket current;
    private volatile boolean running;

    Link(Listener listener) { this.listener = listener; }

    void start() {
        running = true;
        Thread t = new Thread(this::acceptLoop, "isaac-link");
        t.setDaemon(true);
        t.start();
    }

    void stop() {
        running = false;
        closeQuietly(server);
        closeQuietly(current);
        writer.shutdownNow();
    }

    /** Sends one command line to the game (never blocks the caller). */
    void send(String line) {
        final Socket s = current;
        if (s == null) return;
        writer.execute(() -> {
            try {
                OutputStream out = s.getOutputStream();
                out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (Exception e) {
                Log.w(TAG, "send failed", e);
            }
        });
    }

    private void acceptLoop() {
        while (running) {
            try {
                ServerSocket ss = new ServerSocket();
                ss.setReuseAddress(true);
                ss.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT)); // the mod connects over IPv4
                server = ss;
                while (running) {
                    Socket s = ss.accept();
                    s.setTcpNoDelay(true);
                    Socket old = current;
                    current = s;
                    closeQuietly(old);
                    main.post(listener::onConnected);
                    Thread r = new Thread(() -> readLoop(s), "isaac-link-read");
                    r.setDaemon(true);
                    r.start();
                }
            } catch (Exception e) {
                if (!running) return;
                Log.w(TAG, "server error, retrying", e);
                closeQuietly(server);
                try { Thread.sleep(1000); } catch (InterruptedException ie) { return; }
            }
        }
    }

    private void readLoop(Socket s) {
        try (BufferedReader in = new BufferedReader(
                new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                // Batch everything already buffered into one main-thread post (one redraw).
                final List<String> batch = new ArrayList<>();
                batch.add(line);
                while (in.ready() && (line = in.readLine()) != null) batch.add(line);
                main.post(() -> listener.onLines(batch));
            }
        } catch (Exception ignored) {
            // socket closed or replaced
        }
        if (current == s) {
            current = null;
            main.post(listener::onDisconnected);
        }
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c != null) try { c.close(); } catch (Exception ignored) {}
    }
}
