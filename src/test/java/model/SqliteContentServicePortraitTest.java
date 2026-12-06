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

/** Feature i, model half: the agent row remembers the generated file name. */
class SqliteContentServicePortraitTest {
    @TempDir Path temporary;

    private final Session admin = new Session("admin", Role.ADMIN);
    private final Session reader = new Session("reader", Role.STANDARD);
    private Path database;

    private SqliteContentService service() throws Exception {
        database = temporary.resolve("portrait.db");
        SqliteAuditLogRepository audit = new SqliteAuditLogRepository(database);
        audit.initialize();
        SqliteContentService service = new SqliteContentService(database, audit, mock(FileHandler.class));
        service.initialize();
        service.add(ContentType.FACILITY, List.of("Blackwood Annex", "BWA"), admin);
        service.add(ContentType.AGENT, List.of("Cardinal", "1931-02-14", "", "Langley.", "1"), admin);
        return service;
    }

    @Test
    void anAgentStartsWithNoPortrait() throws Exception {
        assertEquals("", service().portraitFor(1, reader));
    }

    @Test
    void thePortraitNameCanBeSetReplacedAndReadBack() throws Exception {
        SqliteContentService service = service();

        service.setPortrait(1, "first.png", admin);
        assertEquals("first.png", service.portraitFor(1, reader));
        service.setPortrait(1, "second.jpg", admin);
        assertEquals("second.jpg", service.portraitFor(1, reader));
    }

    @Test
    void theNameIsNotPartOfTheAgentsEditableFields() throws Exception {
        SqliteContentService service = service();
        service.setPortrait(1, "first.png", admin);

        assertEquals(ContentType.AGENT.fields.size(), service.read(ContentType.AGENT, 1, reader).values().size());
        assertTrue(service.search("first.png", reader).isEmpty());
    }

    @Test
    void onlyAnAdministratorMaySetOneAndASessionIsRequiredToRead() throws Exception {
        SqliteContentService service = service();

        assertThrows(ProgramControlException.class, () -> service.setPortrait(1, "a.png", reader));
        assertThrows(ProgramControlException.class, () -> service.portraitFor(1, null));
    }

    @Test
    void anUnknownAgentIsRefusedOnBothCalls() throws Exception {
        SqliteContentService service = service();

        assertThrows(ProgramControlException.class, () -> service.portraitFor(404, reader));
        assertThrows(ProgramControlException.class, () -> service.setPortrait(404, "a.png", admin));
    }

    @Test
    void settingAPortraitIsAuditedAsAnAgentUpdate() throws Exception {
        SqliteContentService service = service();

        service.setPortrait(1, "a.png", admin);

        assertTrue(service.audit(admin).stream().anyMatch(entry ->
                entry.getContentType() == AuditContentType.AGENT
                        && entry.getEventType() == AuditEventType.UPDATE
                        && entry.getContentId() == 1));
    }

    @Test
    void aDatabaseWithoutTheColumnGainsIt() throws Exception {
        SqliteContentService service = service();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("ALTER TABLE agents DROP COLUMN portrait");
        }

        service.initialize();

        assertEquals("", service.portraitFor(1, reader));
    }
}
