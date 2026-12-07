package model;

import controller.ProgramControlException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * A mission's rules and status, and an agent's status.
 *
 * An inactive mission has no current agents. An inactive or dead agent has no
 * current assignments. Ending the last assignment of an active mission is
 * refused until the mission is deactivated or another agent covers it.
 */
class SqliteContentServiceStatusTest {

    private static final List<String> NIGHTFALL =
            List.of("Operation Nightfall", "Watch the north gate.", "2026-12-04");

    @TempDir Path temporary;

    private final Session admin = new Session("admin", Role.ADMIN);
    private final Session reader = new Session("reader", Role.STANDARD);

    private SqliteContentService service() throws Exception {
        Path database = temporary.resolve("status.db");
        SqliteAuditLogRepository audit = new SqliteAuditLogRepository(database);
        audit.initialize();
        SqliteContentService service =
                new SqliteContentService(database, audit, mock(FileHandler.class));
        service.initialize();
        service.add(ContentType.FACILITY, List.of("Blackwood Annex", "BWA"), admin);
        service.add(ContentType.AGENT,
                List.of("Cardinal", "1931-02-14", "", "Langley.", "1"), admin);
        service.add(ContentType.AGENT,
                List.of("Nightjar", "1940-06-01", "", "Berlin.", "1"), admin);
        return service;
    }

    /** A mission with Cardinal (agent 1) as its only agent. */
    private int mission(SqliteContentService service) throws Exception {
        return service.addMission(NIGHTFALL, 1, 1, admin);
    }

    /* Feature a: the rules selector. */

    @Test
    void aNewMissionRunsUnderTheDefaultRules() throws Exception {
        SqliteContentService service = service();

        assertEquals(MissionRules.LONDON, service.rulesFor(mission(service), reader));
    }

    @Test
    void theRulesCanBeChangedAndReadBack() throws Exception {
        SqliteContentService service = service();
        int id = mission(service);

        service.setRules(id, MissionRules.MOSCOW, admin);

        assertEquals(MissionRules.MOSCOW, service.rulesFor(id, reader));
    }

    @Test
    void aStandardUserMayReadButNotChangeTheRules() throws Exception {
        SqliteContentService service = service();
        int id = mission(service);

        assertEquals(MissionRules.LONDON, service.rulesFor(id, reader));
        assertThrows(ProgramControlException.class,
                () -> service.setRules(id, MissionRules.MOSCOW, reader));
    }

    @Test
    void changingTheRulesIsAuditedAgainstTheMission() throws Exception {
        SqliteContentService service = service();
        int id = mission(service);

        service.setRules(id, MissionRules.MOSCOW, admin);

        assertTrue(service.audit(admin).stream().anyMatch(entry ->
                entry.getContentType() == AuditContentType.MISSION
                        && entry.getEventType() == AuditEventType.UPDATE
                        && entry.getContentId() == id));
    }

    @Test
    void theRulesOfAMissionThatDoesNotExistCannotBeReadOrSet() throws Exception {
        SqliteContentService service = service();

        assertThrows(ProgramControlException.class, () -> service.rulesFor(404, reader));
        assertThrows(ProgramControlException.class,
                () -> service.setRules(404, MissionRules.MOSCOW, admin));
    }

    /* Feature b: the mission status selector. */

    @Test
    void aNewMissionIsActive() throws Exception {
        SqliteContentService service = service();

        assertEquals(MissionStatus.ACTIVE, service.missionStatusFor(mission(service), reader));
    }

    @Test
    void aMissionCanBeDeactivatedAndReactivated() throws Exception {
        SqliteContentService service = service();
        int id = mission(service);

        service.setMissionStatus(id, MissionStatus.INACTIVE, admin);
        assertEquals(MissionStatus.INACTIVE, service.missionStatusFor(id, reader));

        service.setMissionStatus(id, MissionStatus.ACTIVE, admin);
        assertEquals(MissionStatus.ACTIVE, service.missionStatusFor(id, reader));
    }

    @Test
    void anInactiveMissionRefusesAnotherAgent() throws Exception {
        SqliteContentService service = service();
        int id = mission(service);
        service.setMissionStatus(id, MissionStatus.INACTIVE, admin);

        assertThrows(ProgramControlException.class, () -> service.assignAgent(id, 2, admin));

        assertTrue(service.agentsFor(id, reader).isEmpty());
    }

    @Test
    void deactivatingAMissionEndsItsAssignmentsAndPreservesHistory() throws Exception {
        SqliteContentService service = service();
        int id = mission(service);
        service.assignAgent(id, 2, admin);

        service.setMissionStatus(id, MissionStatus.INACTIVE, admin);
        service.initialize();
        service.initialize();

        assertTrue(service.agentsFor(id, reader).isEmpty());
        for (int agentId : List.of(1, 2)) {
            assertTrue(service.missionsFor(agentId, reader).isEmpty());
            assertEquals(1, service.missionHistoryFor(agentId, reader).size());
            assertFalse(service.missionHistoryFor(agentId, reader).get(0).current());
        }
        service.setAgentStatus(1, AgentStatus.DEAD, admin);
        assertEquals(AgentStatus.DEAD, service.agentStatusFor(1, reader));
    }

    @Test
    void failedDeactivationAuditRollsBackStatusAssignmentsAndHistory() throws Exception {
        SqliteContentService service = service();
        int id = mission(service);
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + temporary.resolve("status.db"));
             var statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TRIGGER refuse_status_audit BEFORE INSERT ON audit_log "
                    + "WHEN NEW.event_type = 'UPDATE' BEGIN SELECT RAISE(ABORT, 'audit unavailable'); END");
        }

        assertThrows(ProgramControlException.class,
                () -> service.setMissionStatus(id, MissionStatus.INACTIVE, admin));

        assertEquals(MissionStatus.ACTIVE, service.missionStatusFor(id, reader));
        assertEquals(1, service.agentsFor(id, reader).size());
        assertTrue(service.missionHistoryFor(1, reader).get(0).current());
    }

    @Test
    void startupMigratesLegacyInactiveAssignmentsAndTheirDeleteTrigger() throws Exception {
        SqliteContentService service = service();
        int id = mission(service);
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + temporary.resolve("status.db"));
             var statement = connection.createStatement()) {
            statement.executeUpdate("UPDATE missions SET status = 'INACTIVE' WHERE id = " + id);
            statement.executeUpdate("DROP TRIGGER protect_last_mission_agent_delete");
            statement.executeUpdate("CREATE TRIGGER protect_last_mission_agent_delete BEFORE DELETE ON mission_agents "
                    + "BEGIN SELECT RAISE(ABORT, 'legacy trigger'); END");
        }

        service.initialize();
        service.initialize();

        assertEquals(MissionStatus.INACTIVE, service.missionStatusFor(id, reader));
        assertTrue(service.agentsFor(id, reader).isEmpty());
        assertEquals(1, service.missionHistoryFor(1, reader).size());
        assertFalse(service.missionHistoryFor(1, reader).get(0).current());
    }

    @Test
    void anInactiveMissionStillAcceptsABrief() throws Exception {
        SqliteContentService service = service();
        int id = mission(service);
        service.setMissionStatus(id, MissionStatus.INACTIVE, admin);
        service.add(ContentType.BRIEF, List.of("Gate report", "2026-12-04", "Quiet."), admin);
        int brief = service.list(ContentType.BRIEF, reader).get(0).id();

        service.attachBrief(id, brief, admin);

        assertEquals(1, service.briefsFor(id, reader).size());
    }

    @Test
    void reactivatingAMissionLetsItTakeAgentsAgain() throws Exception {
        SqliteContentService service = service();
        int id = mission(service);
        service.setMissionStatus(id, MissionStatus.INACTIVE, admin);
        service.setMissionStatus(id, MissionStatus.ACTIVE, admin);

        service.assignAgent(id, 2, admin);

        assertEquals(List.of("Nightjar"), service.agentsFor(id, reader).stream()
                .map(entry -> entry.values().get(0)).toList());
    }

    @Test
    void aStandardUserMayReadButNotChangeAMissionStatus() throws Exception {
        SqliteContentService service = service();
        int id = mission(service);

        assertEquals(MissionStatus.ACTIVE, service.missionStatusFor(id, reader));
        assertThrows(ProgramControlException.class,
                () -> service.setMissionStatus(id, MissionStatus.INACTIVE, reader));
    }

    @Test
    void changingAMissionStatusIsAudited() throws Exception {
        SqliteContentService service = service();
        int id = mission(service);

        service.setMissionStatus(id, MissionStatus.INACTIVE, admin);

        assertTrue(service.audit(admin).stream().anyMatch(entry ->
                entry.getContentType() == AuditContentType.MISSION
                        && entry.getEventType() == AuditEventType.UPDATE
                        && entry.getContentId() == id));
    }

    /* Feature g: the agent status selector. */

    @Test
    void aNewAgentIsActive() throws Exception {
        SqliteContentService service = service();

        assertEquals(AgentStatus.ACTIVE, service.agentStatusFor(1, reader));
    }

    @Test
    void anAgentStatusCanBeChangedAndReadBack() throws Exception {
        SqliteContentService service = service();

        service.setAgentStatus(2, AgentStatus.DEAD, admin);

        assertEquals(AgentStatus.DEAD, service.agentStatusFor(2, reader));
    }

    @Test
    void anInactiveOrDeadAgentCannotBeAssigned() throws Exception {
        SqliteContentService service = service();
        int id = mission(service);

        for (AgentStatus status : List.of(AgentStatus.INACTIVE, AgentStatus.DEAD)) {
            service.setAgentStatus(2, status, admin);

            assertThrows(ProgramControlException.class, () -> service.assignAgent(id, 2, admin),
                    status.name());
            assertEquals(1, service.agentsFor(id, reader).size());
        }
    }

    @Test
    void deactivatingAnAgentEndsTheAssignmentsTheyHold() throws Exception {
        SqliteContentService service = service();
        int id = mission(service);
        service.assignAgent(id, 2, admin);
        assertEquals(2, service.agentsFor(id, reader).size());

        service.setAgentStatus(2, AgentStatus.INACTIVE, admin);

        assertEquals(List.of("Cardinal"), service.agentsFor(id, reader).stream()
                .map(entry -> entry.values().get(0)).toList());
        assertEquals(List.of(), service.missionsFor(2, reader));
    }

    @Test
    void anAgentWhoIsAMissionsOnlyAgentCannotBeDeactivated() throws Exception {
        SqliteContentService service = service();
        int id = mission(service);

        ProgramControlException thrown = assertThrows(ProgramControlException.class,
                () -> service.setAgentStatus(1, AgentStatus.DEAD, admin));

        assertTrue(thrown.getMessage().contains(Integer.toString(id)), thrown.getMessage());
        assertEquals(AgentStatus.ACTIVE, service.agentStatusFor(1, reader));
        assertEquals(1, service.agentsFor(id, reader).size());
    }

    @Test
    void thatAgentCanBeDeactivatedOnceAnotherAgentCoversTheMission() throws Exception {
        SqliteContentService service = service();
        int id = mission(service);
        service.assignAgent(id, 2, admin);

        service.setAgentStatus(1, AgentStatus.DEAD, admin);

        assertEquals(AgentStatus.DEAD, service.agentStatusFor(1, reader));
        assertEquals(List.of("Nightjar"), service.agentsFor(id, reader).stream()
                .map(entry -> entry.values().get(0)).toList());
    }

    @Test
    void reactivatingAnAgentDoesNotRestoreTheirOldAssignments() throws Exception {
        SqliteContentService service = service();
        int id = mission(service);
        service.assignAgent(id, 2, admin);
        service.setAgentStatus(2, AgentStatus.INACTIVE, admin);

        service.setAgentStatus(2, AgentStatus.ACTIVE, admin);

        assertEquals(List.of(), service.missionsFor(2, reader));
        assertEquals(1, service.agentsFor(id, reader).size());
    }

    @Test
    void aStandardUserMayReadButNotChangeAnAgentStatus() throws Exception {
        SqliteContentService service = service();

        assertEquals(AgentStatus.ACTIVE, service.agentStatusFor(2, reader));
        assertThrows(ProgramControlException.class,
                () -> service.setAgentStatus(2, AgentStatus.DEAD, reader));
    }

    @Test
    void changingAnAgentStatusIsAuditedAgainstTheAgent() throws Exception {
        SqliteContentService service = service();

        service.setAgentStatus(2, AgentStatus.DEAD, admin);

        assertTrue(service.audit(admin).stream().anyMatch(entry ->
                entry.getContentType() == AuditContentType.AGENT
                        && entry.getEventType() == AuditEventType.UPDATE
                        && entry.getContentId() == 2));
    }

    @Test
    void theStatusOfAnAgentThatDoesNotExistCannotBeReadOrSet() throws Exception {
        SqliteContentService service = service();

        assertThrows(ProgramControlException.class, () -> service.agentStatusFor(404, reader));
        assertThrows(ProgramControlException.class,
                () -> service.setAgentStatus(404, AgentStatus.DEAD, admin));
    }

    /* The migration. */

    @Test
    void aDatabaseWrittenBeforeTheColumnsExistedGainsThemWithDefaults() throws Exception {
        Path database = temporary.resolve("status.db");
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE missions (id INTEGER PRIMARY KEY, title TEXT NOT NULL, "
                    + "brief TEXT NOT NULL, date TEXT NOT NULL)");
            statement.executeUpdate("CREATE TABLE facilities (id INTEGER PRIMARY KEY, name TEXT NOT NULL, "
                    + "abbreviation TEXT NOT NULL)");
            statement.executeUpdate("CREATE TABLE agents (id INTEGER PRIMARY KEY, name TEXT NOT NULL, "
                    + "date_of_birth TEXT NOT NULL, date_of_death TEXT NOT NULL, notes TEXT NOT NULL, "
                    + "facility_id INTEGER NOT NULL REFERENCES facilities(id))");
            statement.executeUpdate("INSERT INTO facilities VALUES (1, 'Blackwood Annex', 'BWA')");
            statement.executeUpdate("INSERT INTO agents VALUES (1, 'Cardinal', '1931-02-14', '', 'Langley.', 1)");
            statement.executeUpdate("INSERT INTO missions VALUES "
                    + "(1, 'Operation Nightfall', 'Watch the north gate.', '2026-12-04')");
        }
        SqliteAuditLogRepository audit =
                new SqliteAuditLogRepository(database);
        audit.initialize();
        SqliteContentService reopened = new SqliteContentService(database, audit, mock(FileHandler.class));
        reopened.initialize();
        reopened.initialize();

        assertEquals(NIGHTFALL, reopened.read(ContentType.MISSION, 1, reader).values());
        assertEquals("Cardinal", reopened.read(ContentType.AGENT, 1, reader).values().getFirst());
        assertEquals(MissionRules.LONDON, reopened.rulesFor(1, reader));
        assertEquals(MissionStatus.ACTIVE, reopened.missionStatusFor(1, reader));
        assertEquals(AgentStatus.ACTIVE, reopened.agentStatusFor(1, reader));
        assertEquals(1, reopened.agentsFor(1, reader).size());
        assertEquals(1, reopened.missionHistoryFor(1, reader).size());
    }
}
