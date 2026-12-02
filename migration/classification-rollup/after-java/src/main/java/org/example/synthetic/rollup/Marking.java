package org.example.synthetic.rollup;

/** Made-up marking levels for the synthetic example, lowest to highest. */
public enum Marking {
    LEVEL_1, LEVEL_2, LEVEL_3, LEVEL_4;

    public int rank() {
        return ordinal() + 1;
    }

    public String label() {
        return "LEVEL-" + rank();
    }

    public static Marking ofRank(int rank) {
        return values()[rank - 1];
    }

    public static Marking parse(String label) {
        for (Marking marking : values()) {
            if (marking.label().equals(label)) {
                return marking;
            }
        }
        throw new RollupException("ROLLUP-BADMARKING", "Unknown marking: " + label);
    }
}
