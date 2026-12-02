package org.droiddialogue.esphome;

import org.droiddialogue.core.Dbg;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/** Accepts the TCP connections of the ESPHome native API (Home Assistant connects to the device). */
public final class ApiServer {
    public static final int DEFAULT_PORT = 6053;
    static final int MAX_CONNECTIONS = 6;
    /** Home Assistant pings about every 20 seconds, a client that stays silent much longer is gone. */
    static final int IDLE_TIMEOUT_MS = 150000;

    public interface Handler {
        void onConnected(ApiConnection c);

        void onFrame(ApiConnection c, int type, byte[] payload);

        void onClosed(ApiConnection c);
    }

    private final Handler handler;
    private final List<ApiConnection> connections = new ArrayList<ApiConnection>();
    private ServerSocket server;
    private volatile boolean running;

    public ApiServer(Handler handler) {
        this.handler = handler;
    }

    /** Starts listening and returns the port (useful with port 0 in tests). */
    public int start(int port) throws IOException {
        ServerSocket s = new ServerSocket();
        s.setReuseAddress(true);
        s.bind(new InetSocketAddress(port));
        server = s;
        running = true;
        final ServerSocket fs = s;
        Thread t = new Thread(new Runnable() {
            public void run() {
                acceptLoop(fs);
            }
        }, "api-accept");
        t.setDaemon(true);
        t.start();
        return s.getLocalPort();
    }

    private void acceptLoop(ServerSocket s) {
        while (running) {
            Socket sock;
            try {
                sock = s.accept();
            } catch (IOException e) {
                if (running) {
                    Dbg.d("API: accept failed: " + e);
                }
                return;
            }
            try {
                admit(sock);
            } catch (IOException e) {
                Dbg.d("API: cannot use connection: " + e);
                try {
                    sock.close();
                } catch (IOException ignored) {
                    // nothing more to do
                }
            }
        }
    }

    private void admit(Socket sock) throws IOException {
        sock.setTcpNoDelay(true);
        sock.setKeepAlive(true);
        sock.setSoTimeout(IDLE_TIMEOUT_MS);
        final ApiConnection c = new ApiConnection(sock);
        synchronized (connections) {
            if (connections.size() >= MAX_CONNECTIONS) {
                Dbg.d("API: too many connections, refusing " + c.peer());
                sock.close();
                return;
            }
            connections.add(c);
        }
        c.startWriter();
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    c.readLoop(handler);
                } finally {
                    synchronized (connections) {
                        connections.remove(c);
                    }
                }
            }
        }, "api-read-" + c.peer());
        t.setDaemon(true);
        t.start();
    }

    public int connectionCount() {
        synchronized (connections) {
            return connections.size();
        }
    }

    public void stop() {
        running = false;
        ServerSocket s = server;
        server = null;
        if (s != null) {
            try {
                s.close();
            } catch (IOException e) {
                // ignore
            }
        }
        List<ApiConnection> copy;
        synchronized (connections) {
            copy = new ArrayList<ApiConnection>(connections);
        }
        for (int i = 0; i < copy.size(); i++) {
            copy.get(i).close();
        }
    }
}
