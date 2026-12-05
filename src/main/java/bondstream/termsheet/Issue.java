package bondstream.termsheet;

/** One validation problem, with a stable machine-readable code (written to the rejections file). */
public record Issue(String code, String field, String message) {
    @Override public String toString() { return code + "[" + field + "]: " + message; }
}
