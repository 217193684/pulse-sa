package za.co.tvremote.core;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** One small web request to a device on the home network. */
final class Http {
    static String call(String method, String ip, int port, String path, int timeout) throws IOException {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(ip, port), timeout);
            s.setSoTimeout(timeout);
            s.getOutputStream().write((method + " " + path + " HTTP/1.0\r\nHost: " + ip + ":" + port
                    + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            InputStream in = s.getInputStream();
            byte[] b = new byte[4096];
            long end = System.currentTimeMillis() + 3L * timeout;
            try {
                for (int n; o.size() < 200_000 && System.currentTimeMillis() < end && (n = in.read(b)) > 0; ) o.write(b, 0, n);
            } catch (java.net.SocketTimeoutException e) { if (o.size() == 0) throw e; }
            String r = new String(o.toByteArray(), StandardCharsets.UTF_8);
            if (!r.startsWith("HTTP/")) throw new IOException("not a web answer");
            int sp = r.indexOf(' ');
            int code;
            try { code = Integer.parseInt(r.substring(sp + 1, sp + 4)); } catch (RuntimeException e) { throw new IOException("bad answer"); }
            if (code == 401 || code == 403) throw new IOException("The TV blocked the remote. Turn on control by mobile apps in its settings.");
            if (code >= 400) throw new IOException("The TV answered " + code);
            int i = r.indexOf("\r\n\r\n");
            return i < 0 ? "" : r.substring(i + 4);
        }
    }

    /** Text between <tag> and </tag>. */
    static String tag(String xml, String tag) {
        int a = xml.indexOf("<" + tag + ">");
        int b = a < 0 ? -1 : xml.indexOf("</" + tag + ">", a);
        return b < 0 ? "" : xml.substring(a + tag.length() + 2, b).trim()
                .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
    }
}
