package idv.const_x.utils;

import java.util.LinkedHashMap;
import java.util.Map;

/** Fixed-size cache that evicts entries in insertion order. */
public class FifoCacheMap<K, V> extends LinkedHashMap<K, V> {
    private final int maxCached;

    public FifoCacheMap(int maxCached) {
        super(16, 0.75f, false);
        this.maxCached = maxCached;
    }

    @Override
    protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
        return size() > maxCached;
    }
}
