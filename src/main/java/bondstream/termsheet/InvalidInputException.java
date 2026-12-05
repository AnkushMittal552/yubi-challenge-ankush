package bondstream.termsheet;

import java.util.List;

/** Thrown for any input the engine refuses. Carries every problem found, not just the first. */
public final class InvalidInputException extends Exception {
    private static final long serialVersionUID = 1L;
    private final transient List<Issue> issues;

    public InvalidInputException(List<Issue> issues) {
        super(issues.toString());
        this.issues = List.copyOf(issues);
    }

    public InvalidInputException(String code, String field, String message) {
        this(List.of(new Issue(code, field, message)));
    }

    public List<Issue> issues() { return issues; }

    public String primaryCode() { return issues.isEmpty() ? "E_UNKNOWN" : issues.get(0).code(); }
}
