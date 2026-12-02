package org.droiddialogue.esphome;

import java.io.IOException;
import java.io.InputStream;

/**
 * The plaintext framing of the ESPHome native API: a zero byte, the payload size as a varint, the
 * message type as a varint, then the protobuf payload. (An encrypted connection starts with 0x01
 * instead; that is not supported here, and Home Assistant only uses it for devices that ask for a key.)
 */
public final class Frames {
    /** Largest payload accepted. Audio chunks and every other message are far below this. */
    public static final int MAX_PAYLOAD = 256 * 1024;

    private Frames() {
    }

    public static final class Frame {
        public final int type;
        public final byte[] payload;

        Frame(int type, byte[] payload) {
            this.type = type;
            this.payload = payload;
        }
    }

    public static byte[] encode(int type, byte[] payload) {
        byte[] out = new byte[1 + 5 + 5 + payload.length];
        int p = 0;
        out[p++] = 0;
        p = varint(out, p, payload.length);
        p = varint(out, p, type);
        System.arraycopy(payload, 0, out, p, payload.length);
        p += payload.length;
        byte[] exact = new byte[p];
        System.arraycopy(out, 0, exact, 0, p);
        return exact;
    }

    private static int varint(byte[] out, int p, int v) {
        long x = v & 0xFFFFFFFFL;
        while ((x & ~0x7FL) != 0) {
            out[p++] = (byte) ((x & 0x7F) | 0x80);
            x >>>= 7;
        }
        out[p++] = (byte) x;
        return p;
    }

    /** Reads one frame. Returns null when the other side closed the connection between two frames. */
    public static Frame read(InputStream in) throws IOException {
        int first = in.read();
        if (first < 0) {
            return null;
        }
        if (first == 1) {
            throw new IOException("the peer wants an encrypted connection, which is not supported");
        }
        if (first != 0) {
            throw new IOException("not an ESPHome API frame (first byte " + first + ")");
        }
        long size = readVarint(in);
        long type = readVarint(in);
        if (size > MAX_PAYLOAD) {
            throw new IOException("frame of " + size + " bytes is too large");
        }
        byte[] payload = new byte[(int) size];
        int got = 0;
        while (got < payload.length) {
            int r = in.read(payload, got, payload.length - got);
            if (r < 0) {
                throw new IOException("connection closed inside a frame");
            }
            got += r;
        }
        return new Frame((int) type, payload);
    }

    private static long readVarint(InputStream in) throws IOException {
        long v = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int c = in.read();
            if (c < 0) {
                throw new IOException("connection closed inside a frame header");
            }
            v |= (long) (c & 0x7f) << shift;
            if ((c & 0x80) == 0) {
                return v;
            }
        }
        throw new IOException("frame header too long");
    }
}
