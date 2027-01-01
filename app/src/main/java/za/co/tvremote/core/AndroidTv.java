package za.co.tvremote.core;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;

/** Google TV and Android TV: the same Wi-Fi remote protocol the Google TV app uses. */
final class AndroidTv extends Tv {
    static final int REMOTE = 6466, PAIR = 6467;
    private static final int FEATURES = 1 | 2 | 4 | 32 | 64 | 512; // ping, keys, typing, power, volume, apps
    private static final Map<String, Integer> KEYS = new HashMap<>();

    static {
        Object[] k = {"HOME", 3, "BACK", 4, "UP", 19, "DOWN", 20, "LEFT", 21, "RIGHT", 22, "OK", 23, "VOLUP", 24, "VOLDOWN", 25,
                "POWER", 26, "ENTER", 66, "DEL", 67, "MENU", 82, "SEARCH", 84, "PLAYPAUSE", 85, "STOP", 86, "NEXT", 87, "PREV", 88,
                "REW", 89, "FF", 90, "MUTE", 164, "INFO", 165, "CHUP", 166, "CHDOWN", 167, "GUIDE", 172, "CC", 175, "SETTINGS", 176,
                "INPUT", 178, "RED", 183, "GREEN", 184, "YELLOW", 185, "BLUE", 186};
        for (int i = 0; i < k.length; i += 2) KEYS.put((String) k[i], (Integer) k[i + 1]);
        for (int d = 0; d < 10; d++) KEYS.put("D" + d, 7 + d);
    }

    static Integer keyCode(String name) { return KEYS.get(name); }

    private static final class NotPaired extends IOException { }

    private final Identity id;
    private final Store store;
    private final BlockingQueue<String> codes = new LinkedBlockingQueue<>();
    private volatile SSLSocket sock;
    private int active = FEATURES;
    private volatile int ime, field;

    AndroidTv(String ip, Identity id, Store store, Events ev) { super(ip, ev); this.id = id; this.store = store; }

    @Override void connect() throws IOException {
        // The TV remembers us by certificate, so this still works after the router gives it a new address.
        if ("1".equals(store.get("atv.paired"))) {
            for (int i = 0; i < 2 && !closed; i++) { // twice, so one dropped connection doesn't ask for a new code
                try { start(); return; } catch (NotPaired ignored) { }
                try { Thread.sleep(400); } catch (InterruptedException e) { throw new IOException("cancelled"); }
            }
        }
        pair();
        if (closed) throw new IOException("cancelled");
        try { start(); } catch (NotPaired e) { throw new IOException("The TV did not accept the pairing. Try again."); }
    }

    @Override void code(String c) { codes.offer(c); }

    private static Pb outer() { return new Pb().num(1, 2).num(2, 200); }

    private void send(Pb m) throws IOException {
        SSLSocket s = sock;
        if (s == null) throw new SocketException("not connected");
        byte[] b = m.framed();
        synchronized (this) { s.getOutputStream().write(b); s.getOutputStream().flush(); }
    }

    private static Pb.In expect(InputStream in, int fieldNo) throws IOException {
        Pb.In m = Pb.read(in);
        if (m.num(2) != 200 || !m.has(fieldNo)) throw new IOException("The TV refused pairing (" + m.num(2) + "). Try again.");
        return m;
    }

    private void pair() throws IOException {
        SSLSocket s = id.connect(ip, PAIR, 5000);
        sock = s;
        try {
            if (closed) throw new IOException("cancelled");
            InputStream in = s.getInputStream();
            s.setSoTimeout(10000);
            send(outer().msg(10, new Pb().str(1, "atvremote").str(2, "TV Remote")));
            expect(in, 11);
            Pb hex = new Pb().num(1, 3).num(2, 6);
            send(outer().msg(20, new Pb().msg(1, hex).num(3, 1)));
            expect(in, 20);
            send(outer().msg(30, new Pb().msg(1, hex).num(2, 1)));
            expect(in, 31);
            codes.clear();
            ev.needCode();
            while (true) {
                String c = nextCode();
                byte[] secret = secret(s, c);
                if (secret == null) { ev.wrongCode(); continue; }
                send(outer().msg(40, new Pb().bytes(1, secret)));
                expect(in, 41);
                store.put("atv.paired", "1");
                return;
            }
        } finally {
            sock = null;
            shut(s);
        }
    }

    private String nextCode() throws IOException {
        long end = System.currentTimeMillis() + 180_000;
        while (!closed && System.currentTimeMillis() < end) {
            try {
                String c = codes.poll(300, TimeUnit.MILLISECONDS);
                if (c != null) return c.trim().toUpperCase(java.util.Locale.ROOT);
            } catch (InterruptedException e) { throw new IOException("cancelled"); }
        }
        throw new IOException(closed ? "cancelled" : "No code was typed in time. Try again.");
    }

    /**
     * The code's first two characters check the rest together with both certificates, so a wrong
     * code, or something pretending to be the TV, is caught here. Returns null if it fails.
     */
    private byte[] secret(SSLSocket s, String code) throws IOException {
        if (!code.matches("[0-9A-F]{6}")) return null;
        try {
            RSAPublicKey me = (RSAPublicKey) id.cert.getPublicKey();
            RSAPublicKey tv = (RSAPublicKey) ((X509Certificate) s.getSession().getPeerCertificates()[0]).getPublicKey();
            MessageDigest h = MessageDigest.getInstance("SHA-256");
            h.update(Identity.unsigned(me.getModulus()));
            h.update(Identity.unsigned(me.getPublicExponent()));
            h.update(Identity.unsigned(tv.getModulus()));
            h.update(Identity.unsigned(tv.getPublicExponent()));
            h.update((byte) Integer.parseInt(code.substring(2, 4), 16));
            h.update((byte) Integer.parseInt(code.substring(4, 6), 16));
            byte[] d = h.digest();
            return (d[0] & 0xFF) == Integer.parseInt(code.substring(0, 2), 16) ? d : null;
        } catch (java.security.GeneralSecurityException | ClassCastException e) {
            throw new IOException("This TV uses a pairing type the app does not know.");
        }
    }

    private void start() throws IOException {
        SSLSocket s;
        try { s = id.connect(ip, REMOTE, 4000); } catch (java.net.ConnectException | java.net.NoRouteToHostException e) { throw e; }
        catch (SSLException | SocketException | EOFException e) { throw new NotPaired(); } // it answered, then turned us away
        sock = s;
        boolean ok = false, heard = false;
        try {
            if (closed) throw new IOException("cancelled");
            s.setSoTimeout(6000);
            InputStream in = s.getInputStream();
            while (!ok) {
                Pb.In m;
                try { m = Pb.read(in); } catch (SSLException | EOFException e) {
                    if (!heard) throw new NotPaired();
                    throw e;
                } catch (SocketTimeoutException e) { throw e; } catch (SocketException e) {
                    if (!heard) throw new NotPaired();
                    throw e;
                }
                heard = true;
                handle(m);
                ok = m.has(2) || m.has(40);
            }
            s.setSoTimeout(20000); // the TV pings every 5 seconds
            Thread t = new Thread(() -> listen(s, in), "tv-listen");
            t.setDaemon(true);
            t.start();
        } finally {
            if (!ok) { sock = null; shut(s); }
        }
    }

    private void listen(SSLSocket s, InputStream in) {
        String why = "The TV closed the connection";
        try { while (!closed) handle(Pb.read(in)); } catch (IOException e) { if (e instanceof SocketTimeoutException) why = "The TV stopped answering"; }
        sock = null;
        shut(s);
        if (!closed) ev.lost(why);
    }

    private void handle(Pb.In m) throws IOException {
        if (m.has(8)) send(new Pb().msg(9, new Pb().num(1, m.msg(8).num(1))));
        else if (m.has(1)) {
            active = FEATURES & (int) m.msg(1).num(1);
            send(new Pb().msg(1, new Pb().num(1, active).msg(2, new Pb().num(3, 1).str(4, "1").str(5, "atvremote").str(6, "1.0.0"))));
        } else if (m.has(2)) send(new Pb().msg(2, new Pb().num(1, active)));
        else if (m.has(20)) {
            Pb.In app = m.msg(20).msg(1);
            ime = (int) app.num(1);
            field = (int) m.msg(20).msg(2).num(1);
            if (!app.str(12).isEmpty()) ev.app(app.str(12));
        } else if (m.has(22)) field = (int) m.msg(22).msg(2).num(1);
        else if (m.has(21)) {
            if (ime == 0) ime = (int) m.msg(21).num(1);
            if (field == 0) field = (int) m.msg(21).num(2);
        } else if (m.has(40)) ev.power(m.msg(40).num(1) != 0);
        else if (m.has(50)) ev.volume((int) m.msg(50).num(7), (int) m.msg(50).num(6), m.msg(50).num(8) != 0);
    }

    @Override boolean key(String name, int phase) throws IOException {
        Integer code = KEYS.get(name);
        if (code == null) return false;
        send(new Pb().msg(10, new Pb().num(1, code).num(2, phase == PRESS ? 3 : phase == HOLD ? 1 : 2)));
        return true;
    }

    @Override void text(String t) throws IOException {
        int n = t.length();
        Pb obj = new Pb().num(1, n).num(2, n).str(3, t);
        send(new Pb().msg(21, new Pb().num(1, ime).num(2, field).msg(3, new Pb().num(1, 1).msg(2, obj))));
    }

    @Override void launch(String app) throws IOException {
        send(new Pb().msg(90, new Pb().str(1, app.contains("://") ? app : "market://launch?id=" + app)));
    }

    @Override void close() { super.close(); shut(sock); }
}
