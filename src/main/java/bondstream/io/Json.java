package bondstream.io;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Small, strict JSON reader/writer (no reflection, no dependencies).
 * Numbers parse to BigDecimal so nothing is lost; maps keep insertion order so output is deterministic.
 */
public final class Json {
    private Json() {}

    public static final int MAX_DEPTH = 64;

    public static final class JsonException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public JsonException(String m) { super(m); }
    }

    // ------------------------------------------------------------------ writing

    public static String write(Object o) {
        StringBuilder sb = new StringBuilder();
        write(sb, o, 0, false);
        return sb.toString();
    }

    public static String pretty(Object o) {
        StringBuilder sb = new StringBuilder();
        write(sb, o, 0, true);
        return sb.append('\n').toString();
    }

    private static void write(StringBuilder sb, Object o, int ind, boolean pretty) {
        if (o == null) {
            sb.append("null");
        } else if (o instanceof String s) {
            str(sb, s);
        } else if (o instanceof Boolean b) {
            sb.append(b);
        } else if (o instanceof Double d) {
            sb.append(Double.isFinite(d) ? Fmt.num(d, 10) : "null");
        } else if (o instanceof Float f) {
            sb.append(Double.isFinite(f) ? Fmt.num(f, 8) : "null");
        } else if (o instanceof BigDecimal b) {
            sb.append(b.stripTrailingZeros().toPlainString());
        } else if (o instanceof Number n) {
            sb.append(n);
        } else if (o instanceof Map<?, ?> m) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                nl(sb, ind + 1, pretty);
                str(sb, String.valueOf(e.getKey()));
                sb.append(pretty ? ": " : ":");
                write(sb, e.getValue(), ind + 1, pretty);
            }
            if (!m.isEmpty()) nl(sb, ind, pretty);
            sb.append('}');
        } else if (o instanceof Collection<?> c) {
            sb.append('[');
            boolean first = true;
            for (Object x : c) {
                if (!first) sb.append(',');
                first = false;
                nl(sb, ind + 1, pretty);
                write(sb, x, ind + 1, pretty);
            }
            if (!c.isEmpty()) nl(sb, ind, pretty);
            sb.append(']');
        } else if (o instanceof double[] arr) {
            List<Object> l = new ArrayList<>();
            for (double d : arr) l.add(d);
            write(sb, l, ind, pretty);
        } else {
            str(sb, o.toString());
        }
    }

    private static void nl(StringBuilder sb, int ind, boolean pretty) {
        if (!pretty) return;
        sb.append('\n');
        sb.append("  ".repeat(ind));
    }

    private static void str(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
    }

    // ------------------------------------------------------------------ reading

    public static Object parse(String s) {
        Parser p = new Parser(s);
        p.ws();
        Object v = p.value(0);
        p.ws();
        if (p.i != s.length()) throw new JsonException("trailing characters at offset " + p.i);
        return v;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String s) {
        Object o = parse(s);
        if (!(o instanceof Map)) throw new JsonException("expected a JSON object");
        return (Map<String, Object>) o;
    }

    private static final class Parser {
        final String s;
        int i;

        Parser(String s) { this.s = s; }

        void ws() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }

        char peek() {
            if (i >= s.length()) throw new JsonException("unexpected end of input");
            return s.charAt(i);
        }

        Object value(int depth) {
            if (depth > MAX_DEPTH) throw new JsonException("nesting deeper than " + MAX_DEPTH);
            char c = peek();
            return switch (c) {
                case '{' -> object(depth);
                case '[' -> array(depth);
                case '"' -> string();
                case 't' -> literal("true", Boolean.TRUE);
                case 'f' -> literal("false", Boolean.FALSE);
                case 'n' -> literal("null", null);
                default -> number();
            };
        }

        Object literal(String word, Object v) {
            if (!s.startsWith(word, i)) throw new JsonException("bad literal at offset " + i);
            i += word.length();
            return v;
        }

        Map<String, Object> object(int depth) {
            Map<String, Object> m = new LinkedHashMap<>();
            i++;
            ws();
            if (peek() == '}') {
                i++;
                return m;
            }
            while (true) {
                ws();
                if (peek() != '"') throw new JsonException("expected key at offset " + i);
                String k = string();
                ws();
                if (peek() != ':') throw new JsonException("expected ':' at offset " + i);
                i++;
                ws();
                m.put(k, value(depth + 1));
                ws();
                char c = peek();
                i++;
                if (c == '}') return m;
                if (c != ',') throw new JsonException("expected ',' or '}' at offset " + (i - 1));
            }
        }

        List<Object> array(int depth) {
            List<Object> l = new ArrayList<>();
            i++;
            ws();
            if (peek() == ']') {
                i++;
                return l;
            }
            while (true) {
                ws();
                l.add(value(depth + 1));
                ws();
                char c = peek();
                i++;
                if (c == ']') return l;
                if (c != ',') throw new JsonException("expected ',' or ']' at offset " + (i - 1));
            }
        }

        String string() {
            i++;
            StringBuilder sb = new StringBuilder();
            while (true) {
                char c = peek();
                i++;
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    char e = peek();
                    i++;
                    switch (e) {
                        case '"', '\\', '/' -> sb.append(e);
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'u' -> {
                            if (i + 4 > s.length()) throw new JsonException("bad unicode escape");
                            try {
                                sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            } catch (NumberFormatException ex) {
                                throw new JsonException("bad unicode escape at offset " + i);
                            }
                            i += 4;
                        }
                        default -> throw new JsonException("bad escape at offset " + (i - 1));
                    }
                } else if (c < 0x20) {
                    throw new JsonException("control character in string at offset " + (i - 1));
                } else {
                    sb.append(c);
                }
            }
        }

        BigDecimal number() {
            int st = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            if (st == i) throw new JsonException("unexpected character '" + s.charAt(i) + "' at offset " + i);
            if (i - st > 40) throw new JsonException("number too long at offset " + st);
            try {
                return new BigDecimal(s.substring(st, i));
            } catch (NumberFormatException e) {
                throw new JsonException("bad number at offset " + st);
            }
        }
    }
}
