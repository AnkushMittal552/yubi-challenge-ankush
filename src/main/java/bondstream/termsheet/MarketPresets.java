package bondstream.termsheet;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/** Market presets loaded from presets.properties (classpath, optionally overridden by a file). */
public final class MarketPresets {
    private static final Map<String, Map<String, String>> PRESETS = new ConcurrentHashMap<>();

    static {
        try (InputStream in = MarketPresets.class.getResourceAsStream("/presets.properties")) {
            if (in == null) throw new IllegalStateException("presets.properties missing from classpath");
            load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private MarketPresets() {}

    public static void loadFile(Path p) throws IOException {
        try (Reader r = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
            load(r);
        }
    }

    private static void load(Reader r) throws IOException {
        Properties props = new Properties();
        props.load(r);
        for (String k : props.stringPropertyNames()) {
            int dot = k.indexOf('.');
            if (dot <= 0) continue;
            String preset = k.substring(0, dot).trim().toUpperCase();
            String field = k.substring(dot + 1).trim().toLowerCase();
            PRESETS.computeIfAbsent(preset, x -> new ConcurrentHashMap<>()).put(field, props.getProperty(k).trim());
        }
    }

    public static boolean exists(String preset) {
        return preset != null && PRESETS.containsKey(preset.trim().toUpperCase()) && !preset.equalsIgnoreCase("DEFAULT");
    }

    /** DEFAULT values overlaid with the named preset's values. */
    public static Map<String, String> defaultsFor(String preset) {
        Map<String, String> out = new LinkedHashMap<>(PRESETS.getOrDefault("DEFAULT", Map.of()));
        out.putAll(PRESETS.getOrDefault(preset.trim().toUpperCase(), Map.of()));
        return out;
    }

    public static Set<String> names() {
        Set<String> s = new TreeSet<>(PRESETS.keySet());
        s.remove("DEFAULT");
        return s;
    }

    public static Map<String, Map<String, String>> all() {
        Map<String, Map<String, String>> m = new HashMap<>();
        for (String n : names()) m.put(n, defaultsFor(n));
        return m;
    }
}
