package za.co.tvremote.core;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/** A small WebSocket client. */
final class Ws {
    private static final SecureRandom RND = new SecureRandom();
    private final Socket s;
    private final InputStream in;
    private final OutputStream out;

    Ws(Identity id, String ip, int port, boolean secure, String path) throws IOException {
        if (secure) s = id.connect(ip, port, 4000);
        else { s = new Socket(); s.connect(new InetSocketAddress(ip, port), 4000); s.setTcpNoDelay(true); }
        try {
            s.setSoTimeout(8000);
            in = new java.io.BufferedInputStream(s.getInputStream());
            out = s.getOutputStream();
            byte[] k = new byte[16];
            RND.nextBytes(k);
            out.write(("GET " + path + " HTTP/1.1\r\nHost: " + ip + ":" + port + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: " + Base64.getEncoder().encodeToString(k) + "\r\nSec-WebSocket-Version: 13\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            out.flush();
            StringBuilder h = new StringBuilder();
            while (h.length() < 4 || !h.substring(h.length() - 4).equals("\r\n\r\n")) {
                int c = in.read();
                if (c < 0 || h.length() > 16000) throw new EOFException();
                h.append((char) c);
            }
            if (!h.toString().split("\r\n")[0].contains(" 101")) throw new IOException("The TV refused the connection");
        } catch (IOException | RuntimeException e) { Tv.shut(s); throw e; }
    }

    void timeout(int ms) throws IOException { s.setSoTimeout(ms); }

    void send(String t) throws IOException { frame(1, t.getBytes(StandardCharsets.UTF_8)); }

    void ping() throws IOException { frame(9, new byte[0]); }

    private synchronized void frame(int op, byte[] b) throws IOException {
        java.io.ByteArrayOutputStream f = new java.io.ByteArrayOutputStream();
        f.write(0x80 | op);
        if (b.length < 126) f.write(0x80 | b.length);
        else if (b.length < 65536) { f.write(0x80 | 126); f.write(b.length >> 8); f.write(b.length); }
        else { f.write(0x80 | 127); for (int i = 7; i >= 0; i--) f.write((int) ((long) b.length >> (8 * i))); }
        byte[] m = new byte[4];
        RND.nextBytes(m);
        f.write(m, 0, 4);
        for (int i = 0; i < b.length; i++) f.write(b[i] ^ m[i & 3]);
        out.write(f.toByteArray());
        out.flush();
    }

    /** Waits for the next text message. */
    String read() throws IOException {
        java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
        while (true) {
            byte[] h = Pb.readFully(in, 2);
            int op = h[0] & 15;
            long n = h[1] & 127;
            if (n == 126 || n == 127) {
                byte[] e = Pb.readFully(in, n == 126 ? 2 : 8);
                n = 0;
                for (byte x : e) n = (n << 8) | (x & 0xFF);
            }
            if (n < 0 || n + all.size() > 8_000_000) throw new IOException("message too big");
            byte[] mask = (h[1] & 0x80) != 0 ? Pb.readFully(in, 4) : null;
            byte[] b = Pb.readFully(in, (int) n);
            if (mask != null) for (int i = 0; i < b.length; i++) b[i] ^= mask[i & 3];
            if (op == 8) throw new EOFException();
            if (op == 9) { frame(10, b); continue; }
            if (op == 10) continue;
            all.write(b, 0, b.length);
            if ((h[0] & 0x80) != 0) return new String(all.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    void close() { Tv.shut(s); }
}
