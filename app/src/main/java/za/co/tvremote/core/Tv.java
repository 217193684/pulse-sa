package za.co.tvremote.core;

import java.io.IOException;

/** One television, whatever system it runs. */
abstract class Tv {
    static final int PRESS = 0, HOLD = 1, RELEASE = 2;

    interface Events {
        void needCode();
        void wrongCode();
        void needAllow();
        void power(boolean on);
        void volume(int level, int max, boolean muted);
        void app(String id);
        void lost(String why);
    }

    final String ip;
    final Events ev;
    volatile boolean closed;

    Tv(String ip, Events ev) { this.ip = ip; this.ev = ev; }

    /** Connects and pairs if needed. Returns once the TV is ready for buttons. */
    abstract void connect() throws IOException;

    /** Returns false when this TV has no such button. */
    abstract boolean key(String name, int phase) throws IOException;

    abstract void text(String s) throws IOException;

    abstract void launch(String app) throws IOException;

    /** Ask for the app now on screen; the answer arrives through Events.app. */
    void askApp() throws IOException { }

    void code(String c) { }

    void close() { closed = true; }

    static void shut(java.io.Closeable c) {
        if (c != null) try { c.close(); } catch (IOException | RuntimeException ignored) { }
    }
}
