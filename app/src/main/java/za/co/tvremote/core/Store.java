package za.co.tvremote.core;

/** Small key/value memory. The phone uses private app settings; tests use a map. */
public interface Store {
    String get(String key);
    void put(String key, String value);
}
