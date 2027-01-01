package za.co.tvremote.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Plain Android TVs without Google's remote service (many budget sets), and Fire TV. Works when
 * USB or network debugging is on in the TV's developer options.
 */
final class Adb extends Tv {
    private static final int CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f, OKAY = 0x59414b4f, WRTE = 0x45545257,
            CLSE = 0x45534c43, STLS = 0x534c5453;
    private static final int KEYS = 1;
    private static final Pattern FOCUS = Pattern.compile("TVR_APP.*?u\\d+ ([\\w.]+)/", Pattern.DOTALL);

    private final Identity id;
    private final Store store;
    private final Semaphore ready = new Semaphore(0);
    private final StringBuilder seen = new StringBuilder();
    private volatile Socket sock;
    private volatile int remote;

    Adb(String ip, Identity id, Store store, Events ev) { super(ip, ev); this.id = id; this.store = store; }

    private void send(int cmd, int a, int b, byte[] data) throws IOException {
        Socket s = sock;
        if (s == null) throw new IOException("not connected");
        int sum = 0;
        for (byte x : data) sum += x & 0xFF;
        byte[] m = ByteBuffer.allocate(24 + data.length).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(cmd).putInt(a).putInt(b).putInt(data.length).putInt(sum).putInt(~cmd).put(data).array();
        synchronized (this) { s.getOutputStream().write(m); s.getOutputStream().flush(); }
    }

    private static final class Msg { int cmd, a, b; byte[] data; }

    private static Msg read(InputStream in) throws IOException {
        ByteBuffer h = ByteBuffer.wrap(Pb.readFully(in, 24)).order(ByteOrder.LITTLE_ENDIAN);
        Msg m = new Msg();
        m.cmd = h.getInt(); m.a = h.getInt(); m.b = h.getInt();
        int n = h.getInt();
        if (n < 0 || n > 1 << 20) throw new IOException("bad message");
        m.data = Pb.readFully(in, n);
        return m;
    }

    private static byte[] z(String s) { return (s + "\0").getBytes(StandardCharsets.UTF_8); }

    @Override void connect() throws IOException {
        Socket s = new Socket();
        sock = s;
        boolean ok = false;
        try {
            s.connect(new InetSocketAddress(ip, 5555), 4000);
            s.setTcpNoDelay(true);
            s.setSoTimeout(8000);
            InputStream in = s.getInputStream();
            send(CNXN, 0x01000000, 4096, z("host::tvremote"));
            int tries = 0;
            while (!ok) {
                Msg m;
                try { m = read(in); } catch (SocketTimeoutException e) {
                    throw new IOException(tries > 1 ? "Nobody chose Allow on the TV in time. Try again." : "The TV did not answer");
                }
                if (m.cmd == STLS) throw new IOException("This TV only allows a cable or its own pairing screen for debugging.");
                if (m.cmd == CNXN) {
                    send(OPEN, KEYS, 0, z("shell:"));
                } else if (m.cmd == AUTH && m.a == 1) {
                    if (tries++ == 0) {
                        try { send(AUTH, 2, 0, id.adbSign(m.data)); } catch (java.security.GeneralSecurityException e) { throw new IOException("Could not sign in to the TV"); }
                        catch (IOException e) { throw e; } catch (Exception e) { throw new IOException("Could not sign in to the TV"); }
                    } else {
                        ev.needAllow();
                        s.setSoTimeout(90_000);
                        send(AUTH, 3, 0, z(id.adbPublicKey()));
                    }
                } else if (m.cmd == OKAY && m.b == KEYS) {
                    remote = m.a;
                    ready.release();
                    ok = true;
                } else if (m.cmd == CLSE) throw new IOException("The TV refused the remote");
            }
            s.setSoTimeout(0);
            s.setKeepAlive(true);
            Thread t = new Thread(() -> listen(s, in), "tv-listen");
            t.setDaemon(true);
            t.start();
            ev.power(true);
        } finally { if (!ok) { sock = null; shut(s); } }
    }

    private void listen(Socket s, InputStream in) {
        try {
            while (!closed) {
                Msg m = read(in);
                if (m.cmd == OKAY) ready.release();
                else if (m.cmd == WRTE) { send(OKAY, KEYS, m.a, new byte[0]); look(new String(m.data, StandardCharsets.UTF_8)); }
                else if (m.cmd == CLSE) break;
            }
        } catch (IOException ignored) { }
        sock = null;
        shut(s);
        if (!closed) ev.lost("The TV closed the connection");
    }

    private void look(String t) {
        seen.append(t);
        Matcher m = FOCUS.matcher(seen);
        String app = null;
        while (m.find()) app = m.group(1);
        if (app != null) { seen.setLength(0); ev.app(app); }
        if (seen.length() > 6000) seen.delete(0, seen.length() - 3000);
    }

    /** Types one command into the TV's shell, waiting until it has taken the one before. */
    private void sh(String cmd) throws IOException {
        byte[] all = (cmd + "\n").getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < all.length; i += 1000) {
            try { if (!ready.tryAcquire(6, TimeUnit.SECONDS)) throw new IOException("The TV stopped answering"); } catch (InterruptedException e) { throw new IOException("cancelled"); }
            send(WRTE, KEYS, remote, java.util.Arrays.copyOfRange(all, i, Math.min(all.length, i + 1000)));
        }
    }

    @Override boolean key(String name, int phase) throws IOException {
        Integer c = AndroidTv.keyCode(name);
        if (c == null) return false;
        if (phase == RELEASE) return true;
        sh("input keyevent " + (phase == HOLD ? "--longpress " : "") + c);
        return true;
    }

    private static String quote(String s) { return "'" + s.replace("'", "'\\''") + "'"; }

    @Override void text(String s) throws IOException {
        String clean = s.replaceAll("\\p{Cntrl}", "");
        if (!clean.isEmpty()) sh("input text " + quote(clean.replace(" ", "%s")));
    }

    @Override void launch(String app) throws IOException {
        if (app.contains("://")) { sh("am start -a android.intent.action.VIEW -d " + quote(app)); return; }
        if (!app.matches("[\\w.]+")) throw new IOException("Unknown app");
        sh("monkey -p " + app + " -c android.intent.category.LEANBACK_LAUNCHER 1 >/dev/null 2>&1 || monkey -p " + app + " 1 >/dev/null 2>&1");
    }

    @Override void askApp() throws IOException { sh("echo TVR_APP $(dumpsys window | grep -m1 mCurrentFocus)"); }

    @Override void close() { super.close(); shut(sock); }
}
