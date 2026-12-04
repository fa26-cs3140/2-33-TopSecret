package model;

import java.util.Optional;

/**
 * The tradecraft a mission runs under.
 *
 * The stored value is the constant's name; {@link #label} is what a reader
 * sees. Keeping both here means a selector's options, the validation of a
 * submitted value and the column's contents all come from this one
 * declaration.
 */
public enum MissionRules {
    MOSCOW("Moscow Rules"),
    LONDON("London Rules");

    /** The value stored in missions.rules for a mission created before this column existed. */
    public static final MissionRules DEFAULT = LONDON;

    public final String label;

    MissionRules(String label) {
        this.label = label;
    }

    /** The rules named by a stored or submitted value, empty when it names none. */
    public static Optional<MissionRules> parse(String value) {
        if (value == null) {
            return Optional.empty();
        }
        for (MissionRules rules : values()) {
            if (rules.name().equals(value.trim())) {
                return Optional.of(rules);
            }
        }
        return Optional.empty();
    }
}
