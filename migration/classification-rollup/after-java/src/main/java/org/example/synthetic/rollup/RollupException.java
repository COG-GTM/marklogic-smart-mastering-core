package org.example.synthetic.rollup;

/** A rejected write. The codes match the error names raised by the MarkLogic trigger. */
public class RollupException extends RuntimeException {
    private final String code;

    public RollupException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
