package model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AssignmentRecordTest {
    @Test
    void anEntryWithNoEndIsCurrent() {
        AssignmentRecord record = new AssignmentRecord(3, "Nightfall", "2026-12-04T09:00", null);

        assertTrue(record.current());
        assertEquals("", record.endedAt());
        assertEquals(3, record.missionId());
        assertEquals("Nightfall", record.missionTitle());
        assertEquals("2026-12-04T09:00", record.assignedAt());
    }

    @Test
    void anEntryWithAnEndIsNotCurrent() {
        assertFalse(new AssignmentRecord(3, "Nightfall", "2026-12-04", "2026-12-05").current());
    }

    @Test
    void titleAndStartAreRequired() {
        assertThrows(NullPointerException.class, () -> new AssignmentRecord(1, null, "x", ""));
        assertThrows(NullPointerException.class, () -> new AssignmentRecord(1, "x", null, ""));
    }
}