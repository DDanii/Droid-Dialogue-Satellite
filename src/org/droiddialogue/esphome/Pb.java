package org.droiddialogue.esphome;

import java.nio.charset.Charset;
import java.util.Arrays;

/**
 * The protobuf wire format, just what the ESPHome API needs: varints, fixed 32-bit values, strings and
 * bytes, nested messages. No reflection and no generated code, so it runs on Android 4.0.
 */
public final class Pb {
    public static final int VARINT = 0;
    public static final int FIXED64 = 1;
    public static final int LEN = 2;
    public static final int FIXED32 = 5;

    static final Charset UTF8 = Charset.forName("UTF-8");

    private Pb() {
    }

    /** Builds one message. Every method writes its field, also when the value is the default. */
    public static final class Writer {
        private byte[] buf;
        private int len;

        public Writer() {
            buf = new byte[64];
        }

        private void ensure(int extra) {
            if (len + extra > buf.length) {
                buf = Arrays.copyOf(buf, Math.max(buf.length * 2, len + extra));
            }
        }

        private void rawByte(int b) {
            ensure(1);
            buf[len++] = (byte) b;
        }

        private void rawVarint(long v) {
            while ((v & ~0x7FL) != 0) {
                rawByte((int) ((v & 0x7F) | 0x80));
                v >>>= 7;
            }
            rawByte((int) v);
        }

        private void tag(int field, int wire) {
            rawVarint(((long) field << 3) | wire);
        }

        /** An unsigned 32-bit value (uint32, or an enum). */
        public Writer uint32(int field, long v) {
            tag(field, VARINT);
            rawVarint(v & 0xFFFFFFFFL);
            return this;
        }

        public Writer bool(int field, boolean v) {
            tag(field, VARINT);
            rawByte(v ? 1 : 0);
            return this;
        }

        public Writer string(int field, String s) {
            byte[] b = (s == null ? "" : s).getBytes(UTF8);
            return bytes(field, b, 0, b.length);
        }

        public Writer bytes(int field, byte[] b, int off, int n) {
            tag(field, LEN);
            rawVarint(n);
            ensure(n);
            System.arraycopy(b, off, buf, len, n);
            len += n;
            return this;
        }

        public Writer fixed32(int field, int v) {
            tag(field, FIXED32);
            ensure(4);
            buf[len++] = (byte) v;
            buf[len++] = (byte) (v >>> 8);
            buf[len++] = (byte) (v >>> 16);
            buf[len++] = (byte) (v >>> 24);
            return this;
        }

        public Writer float32(int field, float f) {
            return fixed32(field, Float.floatToIntBits(f));
        }

        /** A nested message, written also when it is empty. */
        public Writer message(int field, Writer sub) {
            byte[] b = sub.toBytes();
            return bytes(field, b, 0, b.length);
        }

        public byte[] toBytes() {
            return Arrays.copyOf(buf, len);
        }
    }

    /**
     * Walks over the fields of one message. Call next() until it returns false and look at field() and
     * wire() to decide what the value is. Unknown fields are simply skipped by not asking for them.
     * Malformed input throws IllegalArgumentException.
     */
    public static final class Reader {
        private final byte[] b;
        private final int end;
        private int pos;
        private int field;
        private int wire;
        private long num;
        private int off;
        private int n;

        public Reader(byte[] data) {
            this(data, 0, data.length);
        }

        Reader(byte[] data, int offset, int length) {
            this.b = data;
            this.pos = offset;
            this.end = offset + length;
        }

        private long varint() {
            long v = 0;
            for (int shift = 0; shift < 70; shift += 7) {
                if (pos >= end) {
                    throw new IllegalArgumentException("truncated varint");
                }
                int c = b[pos++] & 0xff;
                v |= (long) (c & 0x7f) << shift;
                if ((c & 0x80) == 0) {
                    return v;
                }
            }
            throw new IllegalArgumentException("varint too long");
        }

        public boolean next() {
            if (pos >= end) {
                return false;
            }
            long tag = varint();
            long f = tag >>> 3;
            if (f == 0 || f > 0x1FFFFFFFL) {
                throw new IllegalArgumentException("bad field number");
            }
            field = (int) f;
            wire = (int) (tag & 7);
            switch (wire) {
                case VARINT:
                    num = varint();
                    break;
                case FIXED64:
                    need(8);
                    num = 0;
                    for (int i = 7; i >= 0; i--) {
                        num = (num << 8) | (b[pos + i] & 0xffL);
                    }
                    pos += 8;
                    break;
                case LEN:
                    long len = varint();
                    if (len < 0 || len > end - pos) {
                        throw new IllegalArgumentException("truncated field");
                    }
                    off = pos;
                    n = (int) len;
                    pos += n;
                    break;
                case FIXED32:
                    need(4);
                    num = (b[pos] & 0xffL) | (b[pos + 1] & 0xffL) << 8 | (b[pos + 2] & 0xffL) << 16
                            | (b[pos + 3] & 0xffL) << 24;
                    pos += 4;
                    break;
                default:
                    throw new IllegalArgumentException("unsupported wire type " + wire);
            }
            return true;
        }

        private void need(int k) {
            if (end - pos < k) {
                throw new IllegalArgumentException("truncated value");
            }
        }

        public int field() {
            return field;
        }

        public int wire() {
            return wire;
        }

        private void wireIs(int w) {
            if (wire != w) {
                throw new IllegalArgumentException("field " + field + " has wire type " + wire + ", expected " + w);
            }
        }

        public long uint() {
            wireIs(VARINT);
            return num;
        }

        public int int32() {
            wireIs(VARINT);
            return (int) num;
        }

        public boolean bool() {
            wireIs(VARINT);
            return num != 0;
        }

        public int fixed32() {
            wireIs(FIXED32);
            return (int) num;
        }

        public float float32() {
            return Float.intBitsToFloat(fixed32());
        }

        public String string() {
            wireIs(LEN);
            return new String(b, off, n, UTF8);
        }

        public byte[] bytes() {
            wireIs(LEN);
            return Arrays.copyOfRange(b, off, off + n);
        }

        public Reader message() {
            wireIs(LEN);
            return new Reader(b, off, n);
        }
    }
}
