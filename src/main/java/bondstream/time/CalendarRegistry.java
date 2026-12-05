package bondstream.time;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Calendars are data, not code. Built-ins: NULL (every day is a business day),
 * WEEKENDS (Sat/Sun only) and every classpath file listed in calendars/index.txt.
 * Extra calendars can be dropped into a directory as NAME.txt and loaded at run time.
 *
 * File format: one ISO date per line, '#' comments, optional header "weekend=SAT,SUN".
 */
public final class CalendarRegistry {
    private static final Map<String, HolidayCalendar> CALENDARS = new ConcurrentHashMap<>();

    static {
        register(new HolidayCalendar("NULL", Set.of(), List.of()));
        register(new HolidayCalendar("WEEKENDS", EnumSet.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), List.of()));
        try (InputStream idx = CalendarRegistry.class.getResourceAsStream("/calendars/index.txt")) {
            if (idx != null) {
                for (String line : new String(idx.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                    String n = line.trim();
                    if (n.isEmpty() || n.startsWith("#")) continue;
                    try (InputStream in = CalendarRegistry.class.getResourceAsStream("/calendars/" + n + ".txt")) {
                        if (in == null) throw new IllegalStateException("missing calendar resource " + n);
                        register(parse(n, new InputStreamReader(in, StandardCharsets.UTF_8)));
                    }
                }
            }
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private CalendarRegistry() {}

    public static void register(HolidayCalendar c) { CALENDARS.put(c.name().toUpperCase(), c); }

    public static boolean contains(String name) { return CALENDARS.containsKey(name.trim().toUpperCase()); }

    public static HolidayCalendar get(String name) {
        HolidayCalendar c = CALENDARS.get(name.trim().toUpperCase());
        if (c == null) throw new IllegalArgumentException("unknown calendar: " + name + " (known: " + new TreeSet<>(CALENDARS.keySet()) + ")");
        return c;
    }

    public static Set<String> names() { return new TreeSet<>(CALENDARS.keySet()); }

    /** Loads every *.txt in dir as a calendar named after the file. */
    public static int loadDirectory(Path dir) throws IOException {
        int n = 0;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.txt")) {
            for (Path p : ds) {
                String name = p.getFileName().toString().replaceFirst("\\.txt$", "");
                if (name.equalsIgnoreCase("index")) continue;
                try (Reader r = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
                    register(parse(name, r));
                    n++;
                }
            }
        }
        return n;
    }

    public static HolidayCalendar parse(String name, Reader reader) throws IOException {
        EnumSet<DayOfWeek> weekend = EnumSet.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);
        List<LocalDate> hol = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(reader)) {
            String line;
            int ln = 0;
            while ((line = br.readLine()) != null) {
                ln++;
                String s = line.strip();
                int hash = s.indexOf('#');
                if (hash >= 0) s = s.substring(0, hash).strip();
                if (s.isEmpty()) continue;
                if (s.toLowerCase().startsWith("weekend=")) {
                    weekend = EnumSet.noneOf(DayOfWeek.class);
                    for (String w : s.substring(8).split(",")) {
                        if (!w.isBlank()) weekend.add(parseDow(w.strip()));
                    }
                    continue;
                }
                try {
                    hol.add(LocalDate.parse(s));
                } catch (RuntimeException e) {
                    throw new IOException("calendar " + name + " line " + ln + ": bad date '" + s + "'", e);
                }
            }
        }
        return new HolidayCalendar(name.toUpperCase(), weekend, hol);
    }

    private static DayOfWeek parseDow(String s) {
        for (DayOfWeek d : DayOfWeek.values()) {
            if (d.name().startsWith(s.toUpperCase())) return d;
        }
        throw new IllegalArgumentException("bad weekday " + s);
    }
}
