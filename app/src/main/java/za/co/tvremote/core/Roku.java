package za.co.tvremote.core;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** TVs running Roku. */
final class Roku extends Tv {
    private static final Map<String, String> KEYS = new HashMap<>();

    static {
        String[] k = {"HOME", "Home", "BACK", "Back", "UP", "Up", "DOWN", "Down", "LEFT", "Left", "RIGHT", "Right", "OK", "Select",
                "VOLUP", "VolumeUp", "VOLDOWN", "VolumeDown", "MUTE", "VolumeMute", "CHUP", "ChannelUp", "CHDOWN", "ChannelDown",
                "POWER", "Power", "PLAYPAUSE", "Play", "REW", "Rev", "FF", "Fwd", "PREV", "InstantReplay", "INFO", "Info", "MENU", "Info",
                "DEL", "Backspace", "ENTER", "Enter", "SEARCH", "Search"};
        for (int i = 0; i < k.length; i += 2) KEYS.put(k[i], k[i + 1]);
        for (int d = 0; d < 10; d++) KEYS.put("D" + d, "Lit_" + d);
    }

    Roku(String ip, Events ev) { super(ip, ev); }

    @Override void connect() throws IOException {
        String i = Http.call("GET", ip, 8060, "/query/device-info", 4000);
        ev.power(!Http.tag(i, "power-mode").matches("Ready|DisplayOff|Headless"));
        askApp();
    }

    private void press(String k) throws IOException { Http.call("POST", ip, 8060, "/keypress/" + k, 3000); }

    @Override boolean key(String name, int phase) throws IOException {
        String k = KEYS.get(name);
        if (k == null) return false;
        if (phase != RELEASE) press(k);
        return true;
    }

    @Override void text(String s) throws IOException {
        for (int c : s.codePoints().toArray())
            press("Lit_" + URLEncoder.encode(new String(Character.toChars(c)), "UTF-8").replace("+", "%20"));
    }

    @Override void launch(String app) throws IOException {
        if (!app.matches("[\\w.-]+")) throw new IOException("Unknown app");
        Http.call("POST", ip, 8060, "/launch/" + app, 4000);
    }

    @Override void askApp() throws IOException {
        Matcher m = Pattern.compile("<app id=\"([\\w.-]+)\"").matcher(Http.call("GET", ip, 8060, "/query/active-app", 3000));
        if (m.find()) ev.app(m.group(1));
    }
}
