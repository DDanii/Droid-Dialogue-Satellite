package org.droiddialogue.esphome;

import org.droiddialogue.core.Dbg;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.LinkedList;

/**
 * One client of the ESPHome API (normally Home Assistant). Frames to send are queued and written by a
 * thread of their own, so a slow network never blocks the caller; the microphone thread sends audio
 * through here. When the queue is full, audio is dropped (it is real time anyway), everything else
 * is kept, and a client that falls far behind is disconnected.
 */
public final class ApiConnection {
    static final int MAX_QUEUED_AUDIO = 100;
    static final int MAX_QUEUED_FRAMES = 3000;

    private static final class Item {
        final byte[] data;
        final boolean audio;

        Item(byte[] data, boolean audio) {
            this.data = data;
            this.audio = audio;
        }
    }

    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;
    private final String peer;
    private final Object lock = new Object();
    private final LinkedList<Item> queue = new LinkedList<Item>();
    private int queuedAudio;
    private boolean closed;
    private boolean closeWhenDrained;
    private Thread writer;

    // what the satellite keeps per client
    volatile boolean statesSubscribed;
    volatile int logLevel = -1;

    ApiConnection(Socket socket) throws IOException {
        this.socket = socket;
        this.in = socket.getInputStream();
        this.out = socket.getOutputStream();
        this.peer = String.valueOf(socket.getInetAddress() == null ? "?" : socket.getInetAddress().getHostAddress());
    }

    public String peer() {
        return peer;
    }

    public boolean isClosed() {
        synchronized (lock) {
            return closed;
        }
    }

    void startWriter() {
        writer = new Thread(new Runnable() {
            public void run() {
                writeLoop();
            }
        }, "api-write-" + peer);
        writer.setDaemon(true);
        writer.start();
    }

    /** Queues a message. Never blocks. */
    public void send(int type, byte[] payload) {
        enqueue(new Item(Frames.encode(type, payload), false), false);
    }

    /** Queues a message and closes the connection once everything before it was written. */
    public void sendAndClose(int type, byte[] payload) {
        enqueue(new Item(Frames.encode(type, payload), false), true);
    }

    /** Queues a real-time audio message; dropped when the network cannot keep up. */
    public void sendAudio(int type, byte[] payload) {
        enqueue(new Item(Frames.encode(type, payload), true), false);
    }

    private void enqueue(Item item, boolean thenClose) {
        boolean overflow = false;
        synchronized (lock) {
            if (closed) {
                return;
            }
            if (item.audio && queuedAudio >= MAX_QUEUED_AUDIO) {
                return;
            }
            if (queue.size() >= MAX_QUEUED_FRAMES) {
                overflow = true;
            } else {
                queue.addLast(item);
                if (item.audio) {
                    queuedAudio++;
                }
                if (thenClose) {
                    closeWhenDrained = true;
                }
                lock.notifyAll();
            }
        }
        if (overflow) {
            Dbg.d("API: " + peer + " is too slow, disconnecting");
            close();
        }
    }

    private void writeLoop() {
        try {
            while (true) {
                Item item;
                synchronized (lock) {
                    while (queue.isEmpty() && !closed) {
                        if (closeWhenDrained) {
                            break;
                        }
                        lock.wait();
                    }
                    if (closed) {
                        return;
                    }
                    if (queue.isEmpty()) {
                        break; // drained, and a close was requested
                    }
                    item = queue.removeFirst();
                    if (item.audio) {
                        queuedAudio--;
                    }
                }
                out.write(item.data);
                out.flush();
            }
        } catch (IOException e) {
            // the peer went away, the reader notices too
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        close();
    }

    /** Reads frames until the connection ends and hands them to the handler. Runs on the reader thread. */
    void readLoop(ApiServer.Handler handler) {
        try {
            handler.onConnected(this);
            while (true) {
                Frames.Frame f = Frames.read(in);
                if (f == null) {
                    break;
                }
                try {
                    handler.onFrame(this, f.type, f.payload);
                } catch (RuntimeException e) {
                    // one malformed or unexpected message must not take the connection down
                    Dbg.d("API: cannot handle message " + f.type + ": " + e);
                }
            }
        } catch (IOException e) {
            Dbg.d("API: " + peer + " closed: " + e.getMessage());
        } finally {
            close();
            handler.onClosed(this);
        }
    }

    public void close() {
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            queue.clear();
            queuedAudio = 0;
            lock.notifyAll();
        }
        try {
            socket.close();
        } catch (IOException e) {
            // already closed
        }
    }
}
