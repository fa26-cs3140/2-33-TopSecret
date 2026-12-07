package model;

import java.util.Objects;

/** One stretch of an agent's time on a mission. endedAt is empty while it is current. */
public record AssignmentRecord(int missionId, String missionTitle, String assignedAt, String endedAt) {
    public AssignmentRecord {
        Objects.requireNonNull(missionTitle, "missionTitle cannot be null");
        Objects.requireNonNull(assignedAt, "assignedAt cannot be null");
        endedAt = endedAt == null ? "" : endedAt;
    }

    public boolean current() {
        return endedAt.isEmpty();
    }
}