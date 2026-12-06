package view;

import model.AssignmentRecord;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ContentTextHistoryTest {
    @Test
    void aCurrentAssignmentEndsInPresent() {
        AssignmentRecord record = new AssignmentRecord(3, "Operation Nightfall", "2026-12-04T09:30:00", "");

        assertEquals("3. Operation Nightfall (2026-12-04 to present)", ContentText.history(record));
    }

    @Test
    void anEndedAssignmentShowsBothDays() {
        AssignmentRecord record = new AssignmentRecord(3, "Operation Nightfall",
                "2026-12-04T09:30:00", "2026-12-06T10:00:00");

        assertEquals("3. Operation Nightfall (2026-12-04 to 2026-12-06)", ContentText.history(record));
    }

    @Test
    void aStampWithNoTimeIsShownAsItIs() {
        assertEquals("1. X (2026-12-04 to 2026-12-05)",
                ContentText.history(new AssignmentRecord(1, "X", "2026-12-04", "2026-12-05")));
    }
}