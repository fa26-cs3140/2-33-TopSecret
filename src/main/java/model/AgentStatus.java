package model;

import java.util.Optional;

/**
 * Whether an agent is available for work.
 *
 * Only an active agent may hold a current assignment. Moving an agent to
 * INACTIVE or DEAD ends the assignments they hold, in the same transaction as
 * the status change, so the rule holds for stored data and not only for new
 * assignments.
 */
public enum AgentStatus {
    ACTIVE("Active"),
    INACTIVE("Inactive"),
    DEAD("Dead");

    /** The status of an agent created before this column existed, and of a new one. */
    public static final AgentStatus DEFAULT = ACTIVE;

    public final String label;

    AgentStatus(String label) {
        this.label = label;
    }

    /** True when an agent in this status may be assigned to a mission. */
    public boolean assignable() {
        return this == ACTIVE;
    }

    /** The status named by a stored or submitted value, empty when it names none. */
    public static Optional<AgentStatus> parse(String value) {
        if (value == null) {
            return Optional.empty();
        }
        for (AgentStatus status : values()) {
            if (status.name().equals(value.trim())) {
                return Optional.of(status);
            }
        }
        return Optional.empty();
    }
}
