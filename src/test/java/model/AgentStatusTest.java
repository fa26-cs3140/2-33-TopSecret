package model;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Whether an agent is available for work, and what that permits. */
class AgentStatusTest {

    @Test
    void anAgentIsActiveInactiveOrDead() {
        assertEquals(3, AgentStatus.values().length);
        assertEquals(AgentStatus.ACTIVE, AgentStatus.values()[0]);
        assertEquals(AgentStatus.INACTIVE, AgentStatus.values()[1]);
        assertEquals(AgentStatus.DEAD, AgentStatus.values()[2]);
    }

    @Test
    void eachCarriesTheLabelAReaderSees() {
        assertEquals("Active", AgentStatus.ACTIVE.label);
        assertEquals("Inactive", AgentStatus.INACTIVE.label);
        assertEquals("Dead", AgentStatus.DEAD.label);
    }

    @Test
    void theDefaultIsActiveSoStoredAgentsStayUsable() {
        assertEquals(AgentStatus.ACTIVE, AgentStatus.DEFAULT);
    }

    @Test
    void onlyAnActiveAgentMayBeAssigned() {
        assertTrue(AgentStatus.ACTIVE.assignable());
        assertFalse(AgentStatus.INACTIVE.assignable());
        assertFalse(AgentStatus.DEAD.assignable());
    }

    @Test
    void aStoredNameRoundTrips() {
        for (AgentStatus status : AgentStatus.values()) {
            assertEquals(Optional.of(status), AgentStatus.parse(status.name()));
        }
    }

    @Test
    void surroundingSpaceIsIgnored() {
        assertEquals(Optional.of(AgentStatus.INACTIVE), AgentStatus.parse("  INACTIVE  "));
    }

    @Test
    void anythingElseNamesNoStatus() {
        for (String value : new String[]{null, "", " ", "dead", "Deceased", "RETIRED"}) {
            assertTrue(AgentStatus.parse(value).isEmpty(), String.valueOf(value));
        }
    }
}
