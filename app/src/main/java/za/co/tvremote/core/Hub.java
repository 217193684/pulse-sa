package za.co.tvremote.core;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Runs everything behind the remote's screen: finding the TV, staying connected, sending buttons. */
public final class Hub {
    private final Store store;
    private final Consumer<String> ui;
    private final Supplier<List<String>> myIps;
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "tv-send"); t.setDaemon(true); return t; });
    private final Object lock = new Object();

    private Identity id;
    private Tv tv;              // guarded by lock
    private boolean ready, connecting, pairing, awake; // guarded by lock
    private int turn;           // guarded by lock; a higher number cancels older connection attempts
    private String waitingKey;  // guarded by lock
    private long waitingSince;
    private Scanner scanner;    // guarded by lock

    public Hub(Store store, Supplier<List<String>> myIps, Consumer<String> ui) {
        this.store = store;
        this.myIps = myIps;
        this.ui = ui;
    }

    private void tell(Object... kv) { ui.accept(Json.write(Json.obj(kv))); }

    private synchronized Identity me() throws IOException {
        if (id == null) try { id = Identity.load(store); } catch (Exception e) { throw new IOException("Could not create this phone's key"); }
        return id;
    }

    // ---- finding TVs ----

    public void scan() {
        Scanner s = new Scanner();
        synchronized (lock) { if (scanner != null) scanner.stop(); scanner = s; }
        new Thread(() -> {
            List<String> mine = myIps.get();
            if (mine.isEmpty()) { done(s, "nowifi"); return; }
            tell("t", "scan", "on", true);
            s.scan(mine, d -> { if (current(s)) tell("t", "dev", "ip", d.ip, "type", d.type, "name", d.name, "info", s.report(d.ip)); });
            done(s, "");
        }, "scan-main").start();
    }

    private boolean current(Scanner s) { synchronized (lock) { return scanner == s; } }

    private void done(Scanner s, String why) { if (current(s)) tell("t", "scan", "on", false, "why", why); }

    /** Connects to an address typed by hand. */
    public void openIp(String ip) {
        new Thread(() -> {
            Scanner s = new Scanner();
            Scanner.Device d = s.check(ip);
            if (d == null) tell("t", "state", "s", "failed", "msg", "Nothing answered at " + ip + ". Check the address in the TV's network settings.");
            else if (d.type.equals("vidaa") || d.type.equals("other")) tell("t", "dev", "ip", d.ip, "type", d.type, "name", d.name, "info", s.report(ip), "picked", true);
            else open(d.ip, d.type, d.name);
        }, "check").start();
    }

    // ---- connection ----

    public void open(String ip, String type, String name) {
        store.put("tv", Json.write(Json.obj("ip", ip, "type", type, "name", name)));
        synchronized (lock) { awake = true; if (scanner != null) scanner.stop(); }
        start(true);
    }

    public String saved() { String s = store.get("tv"); return s == null ? "" : s; }

    public void forget() {
        stop();
        store.put("tv", null);
    }

    /** The app came to the front. */
    public void wake() {
        synchronized (lock) { awake = true; if (ready || connecting) return; }
        if (!saved().isEmpty()) start(false);
    }

    /** The app went to the back. Pairing keeps going, in case you look away to read the TV. */
    public void sleep() {
        synchronized (lock) { awake = false; if (pairing) return; }
        stop();
    }

    /** Drops the TV because you are choosing another one. */
    public void sleepNow() { synchronized (lock) { if (scanner != null) scanner.stop(); } stop(); }

    private void stop() {
        Tv old;
        synchronized (lock) { turn++; old = tv; tv = null; ready = connecting = pairing = false; waitingKey = null; }
        if (old != null) new Thread(old::close).start();
    }

    private void start(boolean fresh) {
        int mine;
        Tv old;
        synchronized (lock) {
            if (!fresh && connecting) return;
            mine = ++turn;
            old = tv;
            tv = null;
            ready = pairing = false;
            connecting = true;
        }
        if (old != null) new Thread(old::close).start();
        Thread t = new Thread(() -> connectLoop(mine, fresh), "tv-connect");
        t.setDaemon(true);
        t.start();
    }

    private boolean isTurn(int mine) { synchronized (lock) { return turn == mine; } }

    private void connectLoop(int mine, boolean fresh) {
        Map<String, Object> d = Json.parse(saved());
        String ip = Json.str(d.get("ip")), type = Json.str(d.get("type")), name = Json.str(d.get("name"));
        if (ip.isEmpty()) { synchronized (lock) { if (turn == mine) connecting = false; } return; }
        String why = "";
        for (int attempt = 0; attempt < (fresh ? 1 : 3); attempt++) {
            if (!isTurn(mine)) return;
            tell("t", "state", "s", "connecting", "name", name, "type", type);
            Tv t = null;
            try {
                myIps.get(); // settles which Wi-Fi to use; it may have dropped and come back
                t = make(ip, type, mine);
                synchronized (lock) { if (turn != mine) return; tv = t; }
                t.connect();
                String k;
                synchronized (lock) {
                    if (turn != mine) { t.close(); return; }
                    ready = true;
                    connecting = pairing = false;
                    k = System.currentTimeMillis() - waitingSince < 6000 ? waitingKey : null;
                    waitingKey = null;
                }
                tell("t", "state", "s", "ready", "name", name, "type", type, "ip", ip);
                if (k != null && !k.equals("POWER")) key(k, 0);
                return;
            } catch (IOException | RuntimeException e) {
                if (t != null) t.close();
                boolean asked;
                synchronized (lock) { if (turn != mine) return; asked = pairing; pairing = false; tv = null; }
                why = explain(e);
                if (asked) break; // don't put a new code on the TV by ourselves
            }
            if (attempt == 1 && !fresh) { // the router may have given the TV a new address
                String moved = find(type, name, ip, mine);
                if (moved != null) {
                    ip = moved;
                    synchronized (lock) { if (turn != mine) return; }
                    store.put("tv", Json.write(Json.obj("ip", ip, "type", type, "name", name)));
                }
            }
            try { Thread.sleep(700); } catch (InterruptedException e) { return; }
        }
        synchronized (lock) { if (turn != mine) return; connecting = false; }
        tell("t", "state", "s", "failed", "name", name, "type", type, "msg", why);
    }

    private String find(String type, String name, String oldIp, int mine) {
        List<String> ips = myIps.get();
        if (ips.isEmpty()) return null;
        String[] hit = {null};
        new Scanner().scan(ips, d -> { if (d.type.equals(type) && d.name.equals(name) && !d.ip.equals(oldIp)) hit[0] = d.ip; });
        return isTurn(mine) ? hit[0] : null;
    }

    private static String explain(Exception e) {
        String m = String.valueOf(e.getMessage());
        if (e instanceof java.net.SocketTimeoutException || e instanceof java.net.ConnectException || e instanceof java.net.NoRouteToHostException
                || m.contains("timed out") || m.contains("unreachable"))
            return "The TV isn't answering. Check that it is switched on and on the same Wi-Fi as this phone.";
        if (e instanceof javax.net.ssl.SSLException || e instanceof java.net.SocketException || e instanceof java.io.EOFException)
            return "The TV cut the connection. Try again.";
        return m;
    }

    private Tv make(String ip, String type, int mine) throws IOException {
        Tv.Events ev = new Tv.Events() {
            private boolean ok() { return isTurn(mine); }
            private boolean ask() { synchronized (lock) { if (turn != mine) return false; pairing = true; return true; } }
            @Override public void needCode() { if (ask()) tell("t", "state", "s", "code"); }
            @Override public void wrongCode() { if (ok()) tell("t", "badcode"); }
            @Override public void needAllow() { if (ask()) tell("t", "state", "s", "allow"); }
            @Override public void power(boolean on) { if (ok()) tell("t", "power", "on", on); }
            @Override public void volume(int l, int m, boolean mu) { if (ok()) tell("t", "vol", "level", l, "max", m, "muted", mu); }
            @Override public void app(String a) { if (ok()) tell("t", "app", "id", a); }
            @Override public void lost(String why) {
                synchronized (lock) { if (turn != mine) return; ready = false; if (!awake) return; }
                start(false);
            }
        };
        switch (type) {
            case "atv": return new AndroidTv(ip, me(), store, ev);
            case "webos": return new WebOs(ip, me(), store, ev);
            case "roku": return new Roku(ip, ev);
            case "adb": return new Adb(ip, me(), store, ev);
            default: throw new IOException("This TV type can't be controlled from here");
        }
    }

    // ---- the remote ----

    public void code(String c) { Tv t; synchronized (lock) { t = tv; } if (t != null) t.code(c); }

    private interface Act { void on(Tv t) throws IOException; }

    private void send(Act a) {
        io.execute(() -> {
            Tv t;
            synchronized (lock) { t = ready ? tv : null; }
            if (t == null) return;
            try { a.on(t); } catch (IOException | RuntimeException e) {
                synchronized (lock) { if (tv != t) return; ready = false; }
                start(false);
            }
        });
    }

    public void key(String name, int phase) {
        boolean go;
        synchronized (lock) {
            go = ready;
            if (!go && phase == 0) { waitingKey = name; waitingSince = System.currentTimeMillis(); }
        }
        if (!go) {
            if (name.equals("POWER")) {
                String ip = Json.str(Json.parse(saved()).get("ip"));
                io.execute(() -> WebOs.wake(store, ip));
            }
            wake();
            return;
        }
        send(t -> { if (!t.key(name, phase)) tell("t", "toast", "msg", "This TV doesn't have that button"); });
    }

    public void text(String s) { if (!s.isEmpty()) send(t -> t.text(s)); }

    public void launch(String app) { send(t -> { try { t.launch(app); } catch (IOException e) { tell("t", "toast", "msg", "The TV couldn't open that app"); } }); }

    public void askApp() { send(Tv::askApp); }
}
