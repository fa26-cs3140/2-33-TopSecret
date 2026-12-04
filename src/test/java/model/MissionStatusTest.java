package model;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Whether a mission is running, and what that permits. */
class MissionStatusTest {

    @Test
    void aMissionIsEitherActiveOrInactive() {
        assertEquals(2, MissionStatus.values().length);
        assertEquals(MissionStatus.ACTIVE, MissionStatus.values()[0]);
        assertEquals(MissionStatus.INACTIVE, MissionStatus.values()[1]);
    }

    @Test
    void eachCarriesTheLabelAReaderSees() {
        assertEquals("Active", MissionStatus.ACTIVE.label);
        assertEquals("Inactive", MissionStatus.INACTIVE.label);
    }

    @Test
    void theDefaultIsActiveSoStoredMissionsStayUsable() {
        assertEquals(MissionStatus.ACTIVE, MissionStatus.DEFAULT);
    }

    @Test
    void onlyAnActiveMissionTakesOnAnotherAgent() {
        assertTrue(MissionStatus.ACTIVE.acceptsAssignments());
        assertFalse(MissionStatus.INACTIVE.acceptsAssignments());
    }

    @Test
    void aStoredNameRoundTrips() {
        for (MissionStatus status : MissionStatus.values()) {
            assertEquals(Optional.of(status), MissionStatus.parse(status.name()));
        }
    }

    @Test
    void anythingElseNamesNoStatus() {
        for (String value : new String[]{null, "", "  ", "active", "Paused", "DEAD"}) {
            assertTrue(MissionStatus.parse(value).isEmpty(), String.valueOf(value));
        }
    }
}
