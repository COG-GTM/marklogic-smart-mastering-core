package org.example.synthetic.xdr;

import java.util.List;

/**
 * The release rules, the same ones as xdr:decide in the MarkLogic filter library.
 * Markings are made up: LEVEL-1 (lowest) .. LEVEL-4 (highest). Anything
 * unexpected (no policy, no marking, unknown marking) is withheld.
 */
public final class ReleaseRules {
    private static final List<String> LEVELS = List.of("LEVEL-1", "LEVEL-2", "LEVEL-3", "LEVEL-4");

    public record SourceRecord(String id, String title, String marking, boolean releaseHold, String internalNotes) {
    }

    public record Policy(String target, String ceiling, boolean redactNotes) {
    }

    public record Decision(boolean released, String rule) {
    }

    private ReleaseRules() {
    }

    public static Decision decide(SourceRecord record, Policy policy) {
        int ceiling = policy == null ? -1 : LEVELS.indexOf(policy.ceiling());
        if (ceiling < 0) {
            return new Decision(false, "no-policy");
        }
        int marking = record.marking() == null ? -1 : LEVELS.indexOf(record.marking());
        if (marking < 0) {
            return new Decision(false, "unmarked");
        }
        if (record.releaseHold()) {
            return new Decision(false, "release-hold");
        }
        if (marking > ceiling) {
            return new Decision(false, "above-ceiling");
        }
        return new Decision(true, "at-or-below-ceiling");
    }
}
