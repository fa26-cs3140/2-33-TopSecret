package model;

import java.util.Optional;

/**
 * Whether a mission is running.
 *
 * An inactive mission accepts briefs but refuses new agent assignments. It
 * keeps the agents it already had, because a mission requires at least one
 * agent and a trigger enforces that.
 */
public enum MissionStatus {
    ACTIVE("Active"),
    INACTIVE("Inactive");

    /** The status of a mission created before this column existed, and of a new one. */
    public static final MissionStatus DEFAULT = ACTIVE;

    public final String label;

    MissionStatus(String label) {
        this.label = label;
    }

    /** True when a mission in this status may take on another agent. */
    public boolean acceptsAssignments() {
        return this == ACTIVE;
    }

    /** The status named by a stored or submitted value, empty when it names none. */
    public static Optional<MissionStatus> parse(String value) {
        if (value == null) {
            return Optional.empty();
        }
        for (MissionStatus status : values()) {
            if (status.name().equals(value.trim())) {
                return Optional.of(status);
            }
        }
        return Optional.empty();
    }
}
