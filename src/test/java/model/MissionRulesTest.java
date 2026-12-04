package model;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The two sets of rules a mission may run under. */
class MissionRulesTest {

    @Test
    void thereAreExactlyTwoSetsOfRules() {
        assertEquals(2, MissionRules.values().length);
        assertEquals(MissionRules.MOSCOW, MissionRules.values()[0]);
        assertEquals(MissionRules.LONDON, MissionRules.values()[1]);
    }

    @Test
    void eachCarriesTheLabelAReaderSees() {
        assertEquals("Moscow Rules", MissionRules.MOSCOW.label);
        assertEquals("London Rules", MissionRules.LONDON.label);
    }

    @Test
    void theDefaultIsLondonForRowsThatPredateTheColumn() {
        assertEquals(MissionRules.LONDON, MissionRules.DEFAULT);
    }

    @Test
    void aStoredNameRoundTrips() {
        for (MissionRules rules : MissionRules.values()) {
            assertEquals(Optional.of(rules), MissionRules.parse(rules.name()));
        }
    }

    @Test
    void surroundingSpaceIsIgnored() {
        assertEquals(Optional.of(MissionRules.MOSCOW), MissionRules.parse("  MOSCOW "));
    }

    @Test
    void anythingElseNamesNoRules() {
        for (String value : new String[]{null, "", "   ", "moscow", "Londonn", "LONDON RULES"}) {
            assertTrue(MissionRules.parse(value).isEmpty(), String.valueOf(value));
        }
    }
}
