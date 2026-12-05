package bondstream.io;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Minimal RFC-4180 CSV: header row, quoted fields, '#' comment lines, blank lines skipped. */
public final class Csv {
    private Csv() {}

    /** A data row with its 1-based source line number (for error messages). */
    public record Row(int line, Map<String, String> fields) {}

    public static final class CsvException extends IOException {
        private static final long serialVersionUID = 1L;

        public CsvException(String msg) { super(msg); }
    }

    public static List<Row> read(Path p) throws IOException {
        try (Reader r = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
            return read(r);
        }
    }

    public static List<Row> read(Reader reader) throws IOException {
        List<Row> rows = new ArrayList<>();
        BufferedReader br = new BufferedReader(reader);
        List<String> header = null;
        String line;
        int ln = 0;
        while ((line = br.readLine()) != null) {
            ln++;
            if (ln == 1 && line.startsWith("﻿")) line = line.substring(1);
            if (line.isBlank() || line.stripLeading().startsWith("#")) continue;
            List<String> cells = split(line, ln);
            if (header == null) {
                header = new ArrayList<>();
                for (String h : cells) header.add(h.trim().toLowerCase(Locale.ROOT));
                continue;
            }
            Map<String, String> m = new LinkedHashMap<>();
            for (int i = 0; i < header.size(); i++) m.put(header.get(i), i < cells.size() ? cells.get(i).trim() : "");
            if (cells.size() > header.size()) m.put("__extra__", String.valueOf(cells.size() - header.size()));
            rows.add(new Row(ln, m));
        }
        return rows;
    }

    static List<String> split(String line, int ln) throws CsvException {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        cur.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cur.append(c);
                }
            } else if (c == '"' && cur.length() == 0) {
                quoted = true;
            } else if (c == ',') {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        if (quoted) throw new CsvException("line " + ln + ": unterminated quoted field");
        out.add(cur.toString());
        return out;
    }

    public static void write(Path p, List<String> header, List<? extends Map<String, ?>> rows) throws IOException {
        Files.createDirectories(p.toAbsolutePath().getParent());
        try (BufferedWriter w = Files.newBufferedWriter(p, StandardCharsets.UTF_8)) {
            write(w, header, rows);
        }
    }

    public static void write(Writer w, List<String> header, List<? extends Map<String, ?>> rows) throws IOException {
        w.write(String.join(",", header));
        w.write('\n');
        for (Map<String, ?> r : rows) {
            for (int i = 0; i < header.size(); i++) {
                if (i > 0) w.write(',');
                w.write(escape(Fmt.cell(r.get(header.get(i)))));
            }
            w.write('\n');
        }
    }

    static String escape(String s) {
        if (s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0) {
            return '"' + s.replace("\"", "\"\"") + '"';
        }
        return s;
    }
}
