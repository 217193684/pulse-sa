package za.co.tvremote.core;

import java.io.IOException;
import java.net.ConnectException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Looks at every address on the home network and works out which ones are TVs. */
public final class Scanner {
    public static final class Device {
        public String ip, type, name;
        Device(String ip, String type, String name) { this.ip = ip; this.type = type; this.name = name; }
    }

    interface Found { void device(Device d); }

    /** Ports that say what a TV runs: Android TV, webOS, webOS old, Roku, plain Android, VIDAA. */
    private static final int[] TELL = {6466, 3001, 3000, 8060, 5555, 36669};
    /** Ports that only suggest a TV. */
    private static final int[] HINT = {8008, 8001, 8002, 7000, 9080, 56789};

    private final Map<String, Set<Integer>> open = new ConcurrentHashMap<>();
    private final Set<String> alive = ConcurrentHashMap.newKeySet();
    private final Map<String, String[]> upnp = new ConcurrentHashMap<>(); // ip -> name, maker and model
    private volatile boolean stop;

    void stop() { stop = true; }

    void scan(List<String> mine, Found found) {
        ExecutorService pool = Executors.newFixedThreadPool(160, r -> { Thread t = new Thread(r, "scan"); t.setDaemon(true); return t; });
        try {
            List<String> ips = neighbours(mine);
            List<Future<?>> jobs = new ArrayList<>();
            jobs.add(pool.submit(this::ssdp));
            for (int port : TELL) for (String ip : ips) jobs.add(pool.submit(() -> probe(ip, port, 700)));
            finish(jobs);
            for (String ip : alive) {
                for (int port : TELL) if (!ports(ip).contains(port)) jobs.add(pool.submit(() -> probe(ip, port, 1200)));
                for (int port : HINT) jobs.add(pool.submit(() -> probe(ip, port, 1000)));
            }
            finish(jobs);
            Set<String> all = ConcurrentHashMap.newKeySet();
            all.addAll(open.keySet());
            for (String ip : upnp.keySet()) if (ips.contains(ip)) all.add(ip);
            for (String ip : all) jobs.add(pool.submit(() -> {
                Device d = identify(ip);
                if (d != null && !stop) found.device(d);
            }));
            finish(jobs);
        } finally { pool.shutdownNow(); }
    }

    private void finish(List<Future<?>> jobs) {
        for (Future<?> f : jobs) {
            if (stop) break;
            try { f.get(20, TimeUnit.SECONDS); } catch (Exception ignored) { }
        }
        jobs.clear();
    }

    /** Every other address in the same /24 as each of this phone's addresses. */
    static List<String> neighbours(List<String> mine) {
        List<String> r = new ArrayList<>();
        Set<String> self = new java.util.HashSet<>(mine); // never list this phone itself
        try {
            for (java.net.NetworkInterface n : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces()))
                if (!n.isLoopback()) for (InetAddress a : java.util.Collections.list(n.getInetAddresses())) self.add(a.getHostAddress());
        } catch (IOException | RuntimeException ignored) { }
        for (String me : mine) {
            String base = me.substring(0, me.lastIndexOf('.') + 1);
            for (int i = 1; i < 255; i++) {
                String ip = base + i;
                if (!self.contains(ip) && !r.contains(ip)) r.add(ip);
            }
        }
        return r;
    }

    private Set<Integer> ports(String ip) { Set<Integer> p = open.get(ip); return p == null ? java.util.Collections.emptySet() : p; }

    private void probe(String ip, int port, int timeout) {
        if (stop) return;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(ip, port), timeout);
            open.computeIfAbsent(ip, k -> ConcurrentHashMap.newKeySet()).add(port);
            alive.add(ip);
        } catch (ConnectException e) {
            if (String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT).contains("refused")) alive.add(ip);
        } catch (IOException ignored) { }
    }

    /** Checks one address the user typed in. */
    Device check(String ip) {
        for (int p : TELL) probe(ip, p, 1500);
        for (int p : HINT) probe(ip, p, 600);
        return open.containsKey(ip) ? identify(ip) : null;
    }

    private Device identify(String ip) {
        Set<Integer> p = ports(ip);
        String[] u = upnp.get(ip);
        String name = u == null ? "" : u[0], about = u == null ? "" : (u[0] + " " + u[1]).toLowerCase(Locale.ROOT);
        if (p.contains(AndroidTv.REMOTE)) {
            if (name.isEmpty()) name = castName(ip);
            return new Device(ip, "atv", name.isEmpty() ? "Android TV" : name);
        }
        if (p.contains(8060)) {
            try {
                String i = Http.call("GET", ip, 8060, "/query/device-info", 2000);
                if (i.contains("<device-info>")) {
                    String n = Http.tag(i, "friendly-device-name");
                    return new Device(ip, "roku", n.isEmpty() ? "Roku TV" : n);
                }
            } catch (IOException ignored) { }
        }
        if ((p.contains(3001) || p.contains(3000)) && (about.contains("webos") || about.contains("lg ") || p.contains(3001) && p.contains(3000) || hello(ip)))
            return new Device(ip, "webos", name.isEmpty() ? "webOS TV" : name);
        if (p.contains(36669)) return new Device(ip, "vidaa", name.isEmpty() ? "VIDAA TV" : name);
        if (p.contains(5555)) {
            if (name.isEmpty()) name = castName(ip);
            return new Device(ip, "adb", name.isEmpty() ? "Android device" : name);
        }
        boolean router = about.contains("gateway") || about.contains("router") || about.contains("igd");
        boolean hint = false;
        for (int h : HINT) hint |= p.contains(h);
        if (!router && (hint || about.contains("tv") || about.contains("renderer"))) {
            if (name.isEmpty()) name = castName(ip);
            return new Device(ip, "other", name.isEmpty() ? "Unknown device" : name);
        }
        return null;
    }

    /** What was open on an address, for working out an unknown TV. */
    String report(String ip) {
        String[] u = upnp.get(ip);
        return new java.util.TreeSet<>(ports(ip)) + (u == null ? "" : " " + u[0] + " / " + u[1]);
    }

    private static boolean hello(String ip) {
        try { return Http.call("GET", ip, 3000, "/", 1500).toLowerCase(Locale.ROOT).contains("hello world"); } catch (IOException e) { return false; }
    }

    private String castName(String ip) {
        if (!ports(ip).contains(8008)) return "";
        try { return Json.str(Json.parse(Http.call("GET", ip, 8008, "/setup/eureka_info?params=name", 1500)).get("name")); } catch (IOException e) { return ""; }
    }

    private void ssdp() {
        String[] st = {"ssdp:all", "roku:ecp", "urn:dial-multiscreen-org:service:dial:1", "urn:schemas-upnp-org:device:MediaRenderer:1",
                "urn:lge-com:service:webos-second-screen:1"};
        Map<String, String> where = new ConcurrentHashMap<>();
        try (DatagramSocket d = new DatagramSocket()) {
            d.setSoTimeout(400);
            InetAddress g = InetAddress.getByName("239.255.255.250");
            long end = System.currentTimeMillis() + 3000, again = 0;
            byte[] b = new byte[4096];
            while (!stop && System.currentTimeMillis() < end) {
                if (System.currentTimeMillis() > again) {
                    again = System.currentTimeMillis() + 1200;
                    for (String t : st) {
                        byte[] q = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: " + t + "\r\n\r\n").getBytes("US-ASCII");
                        try { d.send(new DatagramPacket(q, q.length, g, 1900)); } catch (IOException ignored) { }
                    }
                }
                DatagramPacket p = new DatagramPacket(b, b.length);
                try { d.receive(p); } catch (java.net.SocketTimeoutException e) { continue; }
                String ip = p.getAddress().getHostAddress();
                alive.add(ip);
                for (String line : new String(p.getData(), 0, p.getLength(), "UTF-8").split("\r?\n"))
                    if (line.toLowerCase(Locale.ROOT).startsWith("location:")) {
                        String loc = line.substring(9).trim();
                        if (!where.containsKey(ip) || loc.toLowerCase(Locale.ROOT).contains("render")) where.put(ip, loc);
                    }
            }
        } catch (IOException ignored) { }
        for (Map.Entry<String, String> e : where.entrySet()) {
            try {
                URI u = URI.create(e.getValue());
                // Only ever read from the device that answered.
                String x = Http.call("GET", e.getKey(), u.getPort() > 0 ? u.getPort() : 80, u.getRawPath() == null || u.getRawPath().isEmpty() ? "/" : u.getRawPath(), 1500);
                upnp.put(e.getKey(), new String[]{Http.tag(x, "friendlyName"),
                        Http.tag(x, "manufacturer") + " " + Http.tag(x, "modelName") + " " + Http.tag(x, "deviceType")});
            } catch (IOException | RuntimeException ignored) { }
        }
    }
}
