package za.co.tvremote.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509ExtendedTrustManager;

/**
 * This phone's own key and certificate. The TV remembers the certificate when you type the
 * pairing code, which is how it knows later commands come from you.
 */
public final class Identity {
    final PrivateKey key;
    final X509Certificate cert;

    private Identity(PrivateKey key, X509Certificate cert) {
        this.key = key;
        this.cert = cert;
    }

    public static synchronized Identity load(Store store) throws Exception {
        String k = store.get("id.key"), c = store.get("id.cert");
        if (k != null && c != null) {
            PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(k)));
            return new Identity(key, parse(Base64.getDecoder().decode(c)));
        }
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair kp = g.generateKeyPair();
        byte[] der = selfSigned(kp);
        store.put("id.key", Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded()));
        store.put("id.cert", Base64.getEncoder().encodeToString(der));
        return new Identity(kp.getPrivate(), parse(der));
    }

    private static X509Certificate parse(byte[] der) throws Exception {
        return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(der));
    }

    /** Opens an encrypted connection, showing our certificate. */
    SSLSocket connect(String ip, int port, int timeoutMs) throws java.io.IOException {
        Socket raw = new Socket();
        try {
            raw.connect(new InetSocketAddress(ip, port), timeoutMs);
            raw.setTcpNoDelay(true);
            raw.setSoTimeout(Math.max(timeoutMs, 5000));
            // A new context each time: some TVs reject a resumed session.
            SSLContext ssl = SSLContext.getInstance("TLS");
            ssl.init(new KeyManager[]{new Keys()}, new TrustManager[]{new AnyTv()}, null);
            SSLSocket s = (SSLSocket) ssl.getSocketFactory().createSocket(raw, ip, port, true);
            s.startHandshake();
            return s;
        } catch (java.io.IOException | RuntimeException e) {
            try { raw.close(); } catch (java.io.IOException ignored) { }
            throw e;
        } catch (java.security.GeneralSecurityException e) {
            try { raw.close(); } catch (java.io.IOException ignored) { }
            throw new java.io.IOException("This phone can't make a secure connection");
        }
    }

    // ---- certificate writing (X.509, DER) ----

    private static byte[] tlv(int tag, byte[]... parts) {
        ByteArrayOutputStream body = new ByteArrayOutputStream(), o = new ByteArrayOutputStream();
        for (byte[] p : parts) body.write(p, 0, p.length);
        int n = body.size();
        o.write(tag);
        if (n < 128) o.write(n);
        else if (n < 256) { o.write(0x81); o.write(n); }
        else { o.write(0x82); o.write(n >> 8); o.write(n); }
        byte[] b = body.toByteArray();
        o.write(b, 0, b.length);
        return o.toByteArray();
    }

    private static byte[] hex(String h) {
        byte[] b = new byte[h.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        return b;
    }

    private static byte[] selfSigned(KeyPair kp) throws Exception {
        byte[] alg = tlv(0x30, hex("06092a864886f70d01010b"), hex("0500")); // sha256WithRSA
        byte[] cn = tlv(0x30, tlv(0x31, tlv(0x30, hex("0603550403"), tlv(0x0c, "TV Remote".getBytes(StandardCharsets.UTF_8)))));
        byte[] dates = tlv(0x30, tlv(0x17, "200101000000Z".getBytes(StandardCharsets.US_ASCII)),
                tlv(0x17, "491231235959Z".getBytes(StandardCharsets.US_ASCII)));
        byte[] tbs = tlv(0x30, tlv(0xa0, tlv(0x02, new byte[]{2})),
                tlv(0x02, new BigInteger(63, new SecureRandom()).add(BigInteger.ONE).toByteArray()),
                alg, cn, dates, cn, kp.getPublic().getEncoded());
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(kp.getPrivate());
        s.update(tbs);
        return tlv(0x30, tbs, alg, tlv(0x03, new byte[]{0}, s.sign()));
    }

    static byte[] unsigned(BigInteger v) {
        byte[] b = v.toByteArray();
        if (b.length > 1 && b[0] == 0) return java.util.Arrays.copyOfRange(b, 1, b.length);
        return b;
    }

    // ---- plain Android (debug bridge) form of the same key ----

    /** Our public key in the format Android's debug bridge expects. */
    String adbPublicKey() {
        BigInteger n = ((RSAPublicKey) cert.getPublicKey()).getModulus();
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        long n0inv = r32.subtract(n.mod(r32).modInverse(r32)).longValue();
        BigInteger rr = BigInteger.ONE.shiftLeft(4096).mod(n);
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(524).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.putInt(64).putInt((int) n0inv).put(little(n)).put(little(rr)).putInt(65537);
        return Base64.getEncoder().encodeToString(b.array()) + " tv@remote";
    }

    private static byte[] little(BigInteger v) {
        byte[] be = unsigned(v), le = new byte[256];
        for (int i = 0; i < be.length; i++) le[i] = be[be.length - 1 - i];
        return le;
    }

    byte[] adbSign(byte[] token) throws Exception {
        Signature s = Signature.getInstance("NONEwithRSA");
        s.initSign(key);
        s.update(hex("3021300906052b0e03021a05000414"));
        s.update(token);
        return s.sign();
    }

    private final class Keys extends X509ExtendedKeyManager {
        @Override public String[] getClientAliases(String t, Principal[] i) { return new String[]{"me"}; }
        @Override public String chooseClientAlias(String[] t, Principal[] i, Socket s) { return "me"; }
        @Override public String chooseEngineClientAlias(String[] t, Principal[] i, SSLEngine e) { return "me"; }
        @Override public String[] getServerAliases(String t, Principal[] i) { return null; }
        @Override public String chooseServerAlias(String t, Principal[] i, Socket s) { return null; }
        @Override public X509Certificate[] getCertificateChain(String a) { return new X509Certificate[]{cert}; }
        @Override public PrivateKey getPrivateKey(String a) { return key; }
    }

    /**
     * TVs on a home network use certificates they made themselves, so no authority vouches for
     * them. The pairing code checks the TV's certificate instead (see AndroidTv).
     */
    private static final class AnyTv extends X509ExtendedTrustManager {
        @Override public void checkClientTrusted(X509Certificate[] c, String a) { }
        @Override public void checkServerTrusted(X509Certificate[] c, String a) { }
        @Override public void checkClientTrusted(X509Certificate[] c, String a, Socket s) { }
        @Override public void checkServerTrusted(X509Certificate[] c, String a, Socket s) { }
        @Override public void checkClientTrusted(X509Certificate[] c, String a, SSLEngine e) { }
        @Override public void checkServerTrusted(X509Certificate[] c, String a, SSLEngine e) { }
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }
}
