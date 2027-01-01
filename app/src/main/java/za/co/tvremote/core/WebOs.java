package za.co.tvremote.core;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** TVs running webOS (LG and the brands that license it). */
final class WebOs extends Tv {
    private static final Map<String, String> BUTTONS = new HashMap<>();
    private static final String REGISTER = ""
            + "{\"forcePairing\":false,\"manifest\":{\"appVersion\":\"1.1\",\"manifestVersion\":1,\"permissions\":[\"LAUNCH\",\"LAUNCH_WEBAP"
            + "P\",\"APP_TO_APP\",\"CLOSE\",\"TEST_OPEN\",\"TEST_PROTECTED\",\"CONTROL_AUDIO\",\"CONTROL_DISPLAY\",\"CONTROL_INPUT_JOYSTICK"
            + "\",\"CONTROL_INPUT_MEDIA_RECORDING\",\"CONTROL_INPUT_MEDIA_PLAYBACK\",\"CONTROL_INPUT_TV\",\"CONTROL_POWER\",\"CONTROL_T"
            + "V_SCREEN\",\"READ_APP_STATUS\",\"READ_CURRENT_CHANNEL\",\"READ_INPUT_DEVICE_LIST\",\"READ_NETWORK_STATE\",\"READ_RUNNING"
            + "_APPS\",\"READ_TV_CHANNEL_LIST\",\"WRITE_NOTIFICATION_TOAST\",\"READ_POWER_STATE\",\"READ_COUNTRY_INFO\",\"CONTROL_INPUT"
            + "_TEXT\",\"CONTROL_MOUSE_AND_KEYBOARD\",\"READ_INSTALLED_APPS\",\"READ_SETTINGS\"],\"signatures\":[{\"signature\":\"eyJhbGd"
            + "vcml0aG0iOiJSU0EtU0hBMjU2Iiwia2V5SWQiOiJ0ZXN0LXNpZ25pbmctY2VydCIsInNpZ25hdHVyZVZlcnNpb24iOjF9.hrVRgjCwXVvE2OOS"
            + "pDZ58hR+59aFNwYDyjQgKk3auukd7pcegmE2CzPCa0bJ0ZsRAcKkCTJrWo5iDzNhMBWRyaMOv5zWSrthlf7G128qvIlpMT0YNY+n/FaOHE73uL"
            + "rS/g7swl3/qH/BGFG2Hu4RlL48eb3lLKqTt2xKHdCs6Cd4RMfJPYnzgvI4BNrFUKsjkcu+WD4OO2A27Pq1n50cMchmcaXadJhGrOqH5YmHdOCj"
            + "5NSHzJYrsW0HPlpuAx/ECMeIZYDh6RMqaFM2DXzdKX9NmmyqzJ3o/0lkk/N97gfVRLW5hA29yeAwaCViZNCP8iC9aO0q9fQojoa7NQnAtw==\","
            + "\"signatureVersion\":1}],\"signed\":{\"appId\":\"com.lge.test\",\"created\":\"20140509\",\"localizedAppNames\":{\"\":\"LG Remot"
            + "e App\",\"ko-KR\":\"\\ub9ac\\ubaa8\\ucee8 \\uc571\",\"zxx-XX\":\"\\u041b\\u0413 R\\u044d\\u043cot\\u044d A\\u041f\\u041f\"},\"local"
            + "izedVendorNames\":{\"\":\"LG Electronics\"},\"permissions\":[\"TEST_SECURE\",\"CONTROL_INPUT_TEXT\",\"CONTROL_MOUSE_AND_KE"
            + "YBOARD\",\"READ_INSTALLED_APPS\",\"READ_LGE_SDX\",\"READ_NOTIFICATIONS\",\"SEARCH\",\"WRITE_SETTINGS\",\"WRITE_NOTIFICATIO"
            + "N_ALERT\",\"CONTROL_POWER\",\"READ_CURRENT_CHANNEL\",\"READ_RUNNING_APPS\",\"READ_UPDATE_INFO\",\"UPDATE_FROM_REMOTE_APP"
            + "\",\"READ_LGE_TV_INPUT_EVENTS\",\"READ_TV_CURRENT_TIME\"],\"serial\":\"2f930e2d2cfe083771f68e4fe7bb07\",\"vendorId\":\"com"
            + ".lge\"}},\"pairingType\":\"PROMPT\"}"
            ;

    static {
        String[] k = {"HOME", "HOME", "BACK", "BACK", "UP", "UP", "DOWN", "DOWN", "LEFT", "LEFT", "RIGHT", "RIGHT", "OK", "ENTER",
                "VOLUP", "VOLUMEUP", "VOLDOWN", "VOLUMEDOWN", "MUTE", "MUTE", "CHUP", "CHANNELUP", "CHDOWN", "CHANNELDOWN",
                "MENU", "MENU", "SETTINGS", "MENU", "INFO", "INFO", "GUIDE", "GUIDE", "CC", "CC", "RED", "RED", "GREEN", "GREEN",
                "YELLOW", "YELLOW", "BLUE", "BLUE", "PLAYPAUSE", "PLAY", "STOP", "STOP", "REW", "REWIND", "FF", "FASTFORWARD"};
        for (int i = 0; i < k.length; i += 2) BUTTONS.put(k[i], k[i + 1]);
        for (int d = 0; d < 10; d++) BUTTONS.put("D" + d, "" + d);
    }

    private final Identity id;
    private final Store store;
    private final AtomicInteger n = new AtomicInteger();
    private volatile Ws main, pad;
    private volatile boolean paused;

    WebOs(String ip, Identity id, Store store, Events ev) { super(ip, ev); this.id = id; this.store = store; }

    @Override void connect() throws IOException {
        Ws w;
        try { w = new Ws(id, ip, 3001, true, "/"); } catch (IOException e) { w = new Ws(id, ip, 3000, false, "/"); }
        main = w;
        boolean ok = false;
        try {
            if (closed) throw new IOException("cancelled");
            register(w);
            w.send(req("ptr", "com.webos.service.networkinput/getPointerInputSocket", null));
            String path = null;
            for (int i = 0; i < 10 && path == null; i++) {
                Map<String, Object> m = Json.parse(w.read());
                if (!"ptr".equals(m.get("id"))) continue;
                path = (String) Json.map(m.get("payload")).get("socketPath");
                if (path == null) throw new IOException("The TV did not allow the remote buttons. Forget the TV and connect again.");
            }
            URI u;
            try { u = URI.create(path); } catch (RuntimeException e) { throw new IOException("The TV gave a bad answer"); }
            boolean tls = "wss".equals(u.getScheme());
            // Always the same TV, whatever address it puts in its answer.
            pad = new Ws(id, ip, u.getPort() > 0 ? u.getPort() : tls ? 3001 : 3000, tls, u.getRawPath());
            pad.timeout(0);
            w.send("{\"id\":\"vol\",\"type\":\"subscribe\",\"uri\":\"ssap://audio/getVolume\"}");
            w.send("{\"id\":\"app\",\"type\":\"subscribe\",\"uri\":\"ssap://com.webos.applicationManager/getForegroundAppInfo\"}");
            w.send(req("net", "com.webos.service.connectionmanager/getinfo", null));
            w.timeout(15000);
            ev.power(true);
            ok = true;
            final Ws mw = w;
            Thread t = new Thread(() -> listen(mw), "tv-listen");
            t.setDaemon(true);
            t.start();
        } finally { if (!ok) { w.close(); if (pad != null) pad.close(); main = pad = null; } }
    }

    private void register(Ws w) throws IOException {
        Map<String, Object> p = Json.parse(REGISTER);
        String saved = store.get("webos.key." + ip);
        if (saved != null) p.put("client-key", saved);
        w.send(Json.write(Json.obj("type", "register", "id", "reg", "payload", p)));
        long end = System.currentTimeMillis() + 90_000;
        while (!closed && System.currentTimeMillis() < end) {
            Map<String, Object> m;
            try { m = Json.parse(w.read()); } catch (SocketTimeoutException e) { continue; }
            Map<String, Object> pl = Json.map(m.get("payload"));
            if ("registered".equals(m.get("type"))) {
                if (pl.get("client-key") != null) store.put("webos.key." + ip, Json.str(pl.get("client-key")));
                return;
            }
            if ("error".equals(m.get("type"))) throw new IOException("The TV said no. Choose Allow on the TV when it asks.");
            if ("PROMPT".equals(pl.get("pairingType"))) ev.needAllow();
        }
        throw new IOException(closed ? "cancelled" : "Nobody chose Allow on the TV in time. Try again.");
    }

    private String req(String id, String uri, Map<String, Object> payload) {
        Map<String, Object> m = Json.obj("id", id, "type", "request", "uri", "ssap://" + uri);
        if (payload != null) m.put("payload", payload);
        return Json.write(m);
    }

    private void listen(Ws w) {
        int quiet = 0;
        try {
            while (!closed) {
                String t;
                try { t = w.read(); quiet = 0; } catch (SocketTimeoutException e) {
                    if (++quiet > 1000) throw e;
                    w.ping();
                    continue;
                }
                Map<String, Object> m = Json.parse(t), p = Json.map(m.get("payload"));
                if ("vol".equals(m.get("id"))) {
                    Map<String, Object> v = p.containsKey("volumeStatus") ? Json.map(p.get("volumeStatus")) : p;
                    Object mute = v.containsKey("muteStatus") ? v.get("muteStatus") : v.get("muted");
                    if (v.containsKey("volume")) ev.volume(Json.num(v.get("volume"), 0), Json.num(v.get("maxVolume"), 100), Boolean.TRUE.equals(mute));
                } else if ("app".equals(m.get("id")) && !Json.str(p.get("appId")).isEmpty()) ev.app(Json.str(p.get("appId")));
                else if ("net".equals(m.get("id"))) {
                    for (String k : new String[]{"wifiInfo", "wiredInfo"}) {
                        String mac = Json.str(Json.map(p.get(k)).get("macAddress"));
                        if (!mac.isEmpty()) store.put("mac." + k + "." + ip, mac);
                    }
                }
            }
        } catch (IOException | RuntimeException ignored) { }
        w.close();
        Ws q = pad;
        if (q != null) q.close();
        main = pad = null;
        if (!closed) ev.lost("The TV closed the connection");
    }

    private void ask(String uri, Map<String, Object> payload) throws IOException {
        Ws w = main;
        if (w == null) throw new IOException("not connected");
        w.send(req("r" + n.incrementAndGet(), uri, payload));
    }

    @Override boolean key(String name, int phase) throws IOException {
        if (phase == RELEASE) return true;
        switch (name) {
            case "POWER": ask("system/turnOff", null); return true;
            case "DEL": ask("com.webos.service.ime/deleteCharacters", Json.obj("count", 1)); return true;
            case "ENTER": ask("com.webos.service.ime/sendEnterKey", null); return true;
            case "INPUT": launch("com.webos.app.inputpicker"); return true;
            default:
        }
        String b = BUTTONS.get(name);
        if (b == null) return false;
        if (name.equals("PLAYPAUSE")) { paused = !paused; b = paused ? "PAUSE" : "PLAY"; }
        Ws p = pad;
        if (p == null) throw new IOException("not connected");
        p.send("type:button\nname:" + b + "\n\n");
        return true;
    }

    @Override void text(String s) throws IOException { ask("com.webos.service.ime/insertText", Json.obj("text", s, "replace", 0)); }

    @Override void launch(String app) throws IOException { ask("system.launcher/launch", Json.obj("id", app)); }

    /** Wakes a sleeping TV, if we learned its hardware address while it was on. */
    static boolean wake(Store store, String ip) {
        boolean sent = false;
        for (String k : new String[]{"wifiInfo", "wiredInfo"}) {
            String mac = store.get("mac." + k + "." + ip);
            if (mac == null || !mac.matches("([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}")) continue;
            byte[] b = new byte[102];
            java.util.Arrays.fill(b, 0, 6, (byte) 0xFF);
            String[] h = mac.split("[:-]");
            for (int i = 6; i < 102; i++) b[i] = (byte) Integer.parseInt(h[i % 6], 16);
            try (DatagramSocket d = new DatagramSocket()) {
                d.setBroadcast(true);
                d.send(new DatagramPacket(b, 102, InetAddress.getByName("255.255.255.255"), 9));
                d.send(new DatagramPacket(b, 102, InetAddress.getByName(ip), 9));
                sent = true;
            } catch (IOException ignored) { }
        }
        return sent;
    }

    @Override void close() {
        super.close();
        Ws a = main, b = pad;
        if (a != null) a.close();
        if (b != null) b.close();
    }
}
