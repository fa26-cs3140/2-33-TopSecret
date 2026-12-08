package model;

import java.util.Optional;

/**
 * Whether a mission is running.
 *
 * An inactive mission accepts briefs but has no current agents: deactivating a
 * mission ends its assignments, which stay in each agent's mission history.
 * protect_last_mission_agent_delete guards the last agent of an active mission
 * only, so deactivating is the way to release one.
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
