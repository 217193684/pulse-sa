package za.co.tvremote.core;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Just enough protocol buffers to talk to an Android TV. */
final class Pb {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    private static void varint(ByteArrayOutputStream o, long v) {
        while ((v & ~0x7FL) != 0) { o.write((int) ((v & 0x7F) | 0x80)); v >>>= 7; }
        o.write((int) v);
    }

    Pb num(int field, long v) { varint(out, ((long) field << 3)); varint(out, v); return this; }

    Pb bytes(int field, byte[] b) {
        varint(out, ((long) field << 3) | 2);
        varint(out, b.length);
        out.write(b, 0, b.length);
        return this;
    }

    Pb str(int field, String s) { return bytes(field, s.getBytes(StandardCharsets.UTF_8)); }

    Pb msg(int field, Pb m) { return bytes(field, m.out.toByteArray()); }

    /** The message with its length in front, ready to send. */
    byte[] framed() {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        varint(f, out.size());
        byte[] b = out.toByteArray();
        f.write(b, 0, b.length);
        return f.toByteArray();
    }

    /** A decoded message: field number to last value (Long or byte[]). */
    static final class In {
        private final Map<Integer, Object> f = new HashMap<>();

        In(byte[] b) throws IOException {
            int[] p = {0};
            while (p[0] < b.length) {
                long tag = var(b, p);
                int field = (int) (tag >>> 3);
                switch ((int) (tag & 7)) {
                    case 0: f.put(field, var(b, p)); break;
                    case 1: p[0] += 8; break;
                    case 5: p[0] += 4; break;
                    case 2:
                        long n = var(b, p);
                        if (n < 0 || n > b.length - p[0]) throw new IOException("bad message");
                        byte[] v = new byte[(int) n];
                        System.arraycopy(b, p[0], v, 0, v.length);
                        p[0] += v.length;
                        f.put(field, v);
                        break;
                    default: throw new IOException("bad message");
                }
            }
        }

        private static long var(byte[] b, int[] p) throws IOException {
            long v = 0;
            for (int s = 0; s < 64; s += 7) {
                if (p[0] >= b.length) throw new IOException("bad message");
                byte c = b[p[0]++];
                v |= (long) (c & 0x7F) << s;
                if (c >= 0) return v;
            }
            throw new IOException("bad message");
        }

        boolean has(int field) { return f.containsKey(field); }
        long num(int field) { Object o = f.get(field); return o instanceof Long ? (Long) o : 0; }
        In msg(int field) throws IOException { Object o = f.get(field); return new In(o instanceof byte[] ? (byte[]) o : new byte[0]); }
        String str(int field) { Object o = f.get(field); return o instanceof byte[] ? new String((byte[]) o, StandardCharsets.UTF_8) : ""; }
    }

    /** Reads one length-prefixed message; throws EOFException when the TV hangs up. */
    static In read(InputStream in) throws IOException {
        int n = 0;
        for (int s = 0; ; s += 7) {
            int c = in.read();
            if (c < 0) throw new EOFException();
            n |= (c & 0x7F) << s;
            if ((c & 0x80) == 0) break;
            if (s > 21) throw new IOException("bad length");
        }
        if (n < 0 || n > 4_000_000) throw new IOException("bad length");
        return new In(readFully(in, n));
    }

    static byte[] readFully(InputStream in, int n) throws IOException {
        byte[] b = new byte[n];
        int got = 0;
        while (got < n) {
            int r = in.read(b, got, n - got);
            if (r < 0) throw new EOFException();
            got += r;
        }
        return b;
    }
}
