package model;

import controller.ProgramControlException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Feature h: an agent's persistent mission history. mission_agents stays "current only". */
class SqliteContentServiceHistoryTest {

    private static final List<String> NIGHTFALL =
            List.of("Operation Nightfall", "Watch the north gate.", "2026-12-04");
    private static final List<String> DAYBREAK =
            List.of("Operation Daybreak", "Watch the south gate.", "2026-12-05");

    @TempDir Path temporary;

    private final Session admin = new Session("admin", Role.ADMIN);
    private final Session reader = new Session("reader", Role.STANDARD);
    private Path database;

    /** Facility 1, agents 1 (Cardinal) and 2 (Nightjar). */
    private SqliteContentService service() throws Exception {
        database = temporary.resolve("history.db");
        SqliteAuditLogRepository audit = new SqliteAuditLogRepository(database);
        audit.initialize();
        SqliteContentService service =
                new SqliteContentService(database, audit, mock(FileHandler.class));
        service.initialize();
        service.add(ContentType.FACILITY, List.of("Blackwood Annex", "BWA"), admin);
        service.add(ContentType.AGENT, List.of("Cardinal", "1931-02-14", "", "Langley.", "1"), admin);
        service.add(ContentType.AGENT, List.of("Nightjar", "1940-06-01", "", "Berlin.", "1"), admin);
        return service;
    }

    @Test
    void creatingAMissionStartsTheFirstAgentsHistory() throws Exception {
        SqliteContentService service = service();
        int mission = service.addMission(NIGHTFALL, 1, 1, admin);

        List<AssignmentRecord> history = service.missionHistoryFor(1, reader);

        assertEquals(1, history.size());
        assertEquals(mission, history.get(0).missionId());
        assertEquals("Operation Nightfall", history.get(0).missionTitle());
        assertFalse(history.get(0).assignedAt().isBlank());
        assertTrue(history.get(0).current());
    }

    @Test
    void assigningAnAgentOpensAnEntryAndAssigningAgainAddsNone() throws Exception {
        SqliteContentService service = service();
        int mission = service.addMission(NIGHTFALL, 1, 1, admin);

        service.assignAgent(mission, 2, admin);
        service.assignAgent(mission, 2, admin);

        assertEquals(1, service.missionHistoryFor(2, reader).size());
    }

    @Test
    void standingAnAgentDownEndsTheEntryButKeepsIt() throws Exception {
        SqliteContentService service = service();
        int mission = service.addMission(NIGHTFALL, 1, 1, admin);
        service.assignAgent(mission, 2, admin);

        service.setAgentStatus(2, AgentStatus.INACTIVE, admin);

        List<AssignmentRecord> history = service.missionHistoryFor(2, reader);
        assertEquals(1, history.size());
        assertFalse(history.get(0).current());
        assertFalse(history.get(0).endedAt().isBlank());
        assertTrue(service.missionsFor(2, reader).isEmpty(), "current assignments are gone");
    }

    @Test
    void anAgentWhoReturnsGetsASecondEntryAfterTheEndedOne() throws Exception {
        SqliteContentService service = service();
        int mission = service.addMission(NIGHTFALL, 1, 1, admin);
        service.assignAgent(mission, 2, admin);
        service.setAgentStatus(2, AgentStatus.INACTIVE, admin);
        service.setAgentStatus(2, AgentStatus.ACTIVE, admin);
        service.assignAgent(mission, 2, admin);

        List<AssignmentRecord> history = service.missionHistoryFor(2, reader);

        assertEquals(2, history.size());
        assertFalse(history.get(0).current());
        assertTrue(history.get(1).current());
    }

    @Test
    void historyListsEveryMissionOldestFirst() throws Exception {
        SqliteContentService service = service();
        int first = service.addMission(NIGHTFALL, 1, 1, admin);
        int second = service.addMission(DAYBREAK, 1, 1, admin);

        List<AssignmentRecord> history = service.missionHistoryFor(1, reader);

        assertEquals(List.of(first, second),
                history.stream().map(AssignmentRecord::missionId).toList());
    }

    @Test
    void anAgentWithNoMissionsOrAnUnknownAgentHasEmptyHistory() throws Exception {
        SqliteContentService service = service();

        assertTrue(service.missionHistoryFor(2, reader).isEmpty());
        assertTrue(service.missionHistoryFor(404, reader).isEmpty());
    }

    @Test
    void aRefusedStandDownLeavesTheHistoryAlone() throws Exception {
        SqliteContentService service = service();
        service.addMission(NIGHTFALL, 1, 1, admin);   // Cardinal is the only agent

        assertThrows(ProgramControlException.class,
                () -> service.setAgentStatus(1, AgentStatus.DEAD, admin));

        assertTrue(service.missionHistoryFor(1, reader).get(0).current());
    }

    @Test
    void readingHistoryIsAuditedAsAReadOfEachMission() throws Exception {
        SqliteContentService service = service();
        int mission = service.addMission(NIGHTFALL, 1, 1, admin);

        service.missionHistoryFor(1, reader);

        assertTrue(service.audit(admin).stream().anyMatch(entry ->
                entry.getContentType() == AuditContentType.MISSION
                        && entry.getEventType() == AuditEventType.READ
                        && entry.getContentId() == mission
                        && entry.getUsername().equals("reader")));
    }

    @Test
    void aSessionIsRequired() throws Exception {
        SqliteContentService service = service();

        assertThrows(ProgramControlException.class, () -> service.missionHistoryFor(1, null));
    }

    @Test
    void restartingDoesNotRestoreAnEndedAssignmentToADeadAgent() throws Exception {
        SqliteContentService service = service();
        int mission = service.addMission(NIGHTFALL, 1, 1, admin);
        service.assignAgent(mission, 2, admin);
        service.setAgentStatus(1, AgentStatus.DEAD, admin);

        service.initialize();
        service.initialize();

        assertTrue(service.missionsFor(1, reader).isEmpty());
        assertEquals(List.of("Nightjar"), service.agentsFor(mission, reader).stream()
                .map(entry -> entry.values().get(0)).toList());
        assertEquals(1, service.missionHistoryFor(1, reader).size());
        assertFalse(service.missionHistoryFor(1, reader).get(0).current());
    }

    @Test
    void assignmentsThatPredateTheTableAreBackfilledOnStartup() throws Exception {
        SqliteContentService service = service();
        service.addMission(NIGHTFALL, 1, 1, admin);
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM agent_mission_history");
        }
        assertTrue(service.missionHistoryFor(1, reader).isEmpty());

        service.initialize();
        service.initialize();   // and starting twice must not duplicate

        List<AssignmentRecord> history = service.missionHistoryFor(1, reader);
        assertEquals(1, history.size());
        assertEquals("2026-12-04", history.get(0).assignedAt());
        assertTrue(history.get(0).current());
    }
}
