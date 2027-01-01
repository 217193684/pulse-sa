import java.util.*;
import za.co.tvremote.core.Hub;
import za.co.tvremote.core.Store;

/** Drives the app's engine from a keyboard: java Try IP[,IP] STATEFILE  then lines such as: scan / open IP TYPE NAME / key OK 0 / code 1A2B3C */
public class Try {
    public static void main(String[] a) throws Exception {
        Properties p = new Properties();
        java.io.File f = new java.io.File(a[1]);
        if (f.exists()) try (java.io.FileReader r = new java.io.FileReader(f)) { p.load(r); }
        Store st = new Store() {
            public synchronized String get(String k) { return p.getProperty(k); }
            public synchronized void put(String k, String v) {
                if (v == null) p.remove(k); else p.setProperty(k, v);
                try (java.io.FileWriter w = new java.io.FileWriter(f)) { p.store(w, null); } catch (java.io.IOException e) { throw new RuntimeException(e); }
            }
        };
        Hub h = new Hub(st, () -> Arrays.asList(a[0].split(",")), s -> System.out.println(s));
        Scanner in = new Scanner(System.in);
        while (in.hasNextLine()) {
            String[] w = in.nextLine().split(" ", 2);
            String x = w.length > 1 ? w[1] : "";
            String[] q = x.split(" ", 3);
            switch (w[0]) {
                case "scan": h.scan(); break;
                case "open": h.open(q[0], q[1], q[2]); break;
                case "ip": h.openIp(x); break;
                case "wake": h.wake(); break;
                case "sleep": h.sleep(); break;
                case "key": h.key(q[0], q.length > 1 ? Integer.parseInt(q[1]) : 0); break;
                case "code": h.code(x); break;
                case "text": h.text(x); break;
                case "launch": h.launch(x); break;
                case "app": h.askApp(); break;
                case "forget": h.forget(); break;
                case "quit": System.exit(0);
                default:
            }
        }
        System.exit(0);
    }
}
