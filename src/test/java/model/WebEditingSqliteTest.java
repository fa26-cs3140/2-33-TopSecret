package model;

import controller.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WebEditingSqliteTest {
    @TempDir Path temporary;
    private final Session admin = new Session("admin", Role.ADMIN);
    private final HttpClient client = HttpClient.newHttpClient();
    private SqliteContentService service;
    private SqliteAuditLogRepository audit;
    private HttpWebServer server;
    private Path database;
    private String base;
    private String cookie;
    private final MutableClock clock = new MutableClock();
    private AuthenticationService accounts;
    private SqliteWebSessionStore sessions;

    @BeforeEach
    void start() throws Exception {
        database = temporary.resolve("editing.db");
        FileHandler files = mock(FileHandler.class);
        new SqliteMissionRepository(files, database, "missing.tsv").initialize();
        audit = new SqliteAuditLogRepository(database);
        audit.initialize();
        service = new SqliteContentService(database, audit, files);
        service.initialize();
        FileHandler credentialFiles = new FileHandlerImpl();
        accounts = new AuthenticationService(new FileCredentialStore(temporary.resolve("credentials.cip"),
                credentialFiles, new SubstitutionCipher(credentialFiles), "key.txt"));
        accounts.createCredentials("admin", "Secret1");
        sessions = new SqliteWebSessionStore(database, clock, Duration.ofMinutes(30));
        sessions.initialize();
        cookie = WebServerController.SESSION_COOKIE + "=" + sessions.create("admin");
        server = new HttpWebServer(new StoredWebAuthentication(accounts), sessions, new ContentController(service, accounts),
                new InetSocketAddress("localhost", 0));
        server.start();
        base = "http://localhost:" + server.address().getPort();
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.close();
        }
    }

    @Test
    void everyTypeCreatesAndUpdatesWithExactlyOneAuditEventAndPersistentValues() throws Exception {
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of());
        create(ContentType.AGENT, List.of("Ghost", "1990-01-01", "", "", "1"), Map.of());
        create(ContentType.BRIEF, List.of("Signal", "2026-11-19", "Details\nSecond line"), Map.of());
        create(ContentType.MISSION, List.of("Nightfall", "Operation", "2026-11-19"),
                Map.of("facility_id", "1", "agent_id", "1"));
        create(ContentType.COUNTRY, List.of("France"), Map.of());
        assertEquals(1, service.facilityFor(1, admin).orElseThrow().id());
        assertEquals(1, service.agentsFor(1, admin).getFirst().id());
        for (ContentType type : ContentType.values()) {
            ContentEntry original = service.read(type, 1, admin);
            String page = get("/edit?type=" + type.table + "&id=1").body();
            assertTrue(page.contains(original.values().getFirst()));
            List<String> updated = new ArrayList<>(original.values());
            updated.set(0, "Updated " + type.table);
            HttpResponse<String> response = save("/update", type, updated, Map.of("id", "1"));
            assertEquals(303, response.statusCode());
            assertEquals("/record?type=" + type.table + "&id=1", response.headers().firstValue("Location").orElseThrow());
            assertEquals(updated, service.read(type, 1, admin).values());
            for (AuditEventType event : List.of(AuditEventType.CREATE, AuditEventType.UPDATE)) {
                assertEquals(1, audit.getAllEntries().stream().filter(entry -> entry.getEventType() == event
                        && entry.getContentType().name().equals(type.name()) && entry.getUsername().equals("admin")).count());
            }
        }
        SqliteContentService reopened = new SqliteContentService(database, audit, mock(FileHandler.class));
        assertEquals("Updated agents", reopened.read(ContentType.AGENT, 1, admin).values().getFirst());
    }

    @Test
    void invalidDatesAndRelationshipsRetainInputAndNeverSavePartialRecords() throws Exception {
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of());
        create(ContentType.AGENT, List.of("Ghost", "1990-01-01", "", "", "1"), Map.of());
        for (String facility : List.of("", "0", "999", "abc")) {
            HttpResponse<String> invalid = save("/create", ContentType.MISSION,
                    List.of("<Unstored>", "Details", "2026-11-19"), Map.of("facility_id", facility, "agent_id", "1"));
            assertEquals(400, invalid.statusCode());
            assertTrue(invalid.body().contains("&lt;Unstored&gt;"));
        }
        HttpResponse<String> missingAgent = save("/create", ContentType.MISSION,
                List.of("Unstored", "Details", "2026-11-19"), Map.of("facility_id", "1", "agent_id", "999"));
        assertEquals(400, missingAgent.statusCode());
        assertTrue(missingAgent.body().contains("value=\"1\" selected"));
        assertEquals(400, save("/create", ContentType.BRIEF, List.of("Bad date", "2026-02-30", "Text"), Map.of()).statusCode());
        assertEquals(400, save("/update", ContentType.AGENT,
                List.of("Ghost", "1990-01-01", "1989-12-31", "Notes", "1"), Map.of("id", "1")).statusCode());
        assertEquals(400, save("/update", ContentType.AGENT,
                List.of("Ghost", "1990-01-01", "", "Notes", "999"), Map.of("id", "1")).statusCode());
        assertEquals(List.of("Ghost", "1990-01-01", "", "", "1"), service.read(ContentType.AGENT, 1, admin).values());
        assertTrue(service.list(ContentType.MISSION, admin).isEmpty());
        assertTrue(service.list(ContentType.BRIEF, admin).isEmpty());
        assertEquals(2, audit.getAllEntries().stream().filter(entry -> entry.getEventType() == AuditEventType.CREATE).count());
        assertFalse(audit.getAllEntries().stream().anyMatch(entry -> entry.getEventType() == AuditEventType.UPDATE));
    }

    @Test
    void editingActivityRefreshesPersistentSessionsButIdleFormsCannotWriteAfterRelogin() throws Exception {
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of());
        clock.advance(Duration.ofMinutes(25));
        String csrf = csrf(get("/edit?type=facilities&id=1").body());
        clock.advance(Duration.ofMinutes(25));
        assertEquals(303, post("/update", "type=facilities&id=1&name=South&abbreviation=SO&csrf=" + csrf).statusCode());
        clock.advance(Duration.ofMinutes(31));
        assertEditingBlocked(csrf);
        HttpResponse<String> login = post("/login", "username=admin&password=Secret1");
        assertEquals(303, login.statusCode());
        cookie = login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        assertEquals(400, post("/update", "type=facilities&id=1&name=Stale&abbreviation=NO&csrf=" + csrf).statusCode());
        assertEquals(List.of("South", "SO"), service.read(ContentType.FACILITY, 1, admin).values());
        assertEquals(303, save("/update", ContentType.FACILITY, List.of("Fresh", "FR"), Map.of("id", "1")).statusCode());
    }

    @Test
    void terminalRevocationBlocksLoadedEditingFormsWithoutEndingOtherSessions() throws Exception {
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of());
        String csrf = csrf(get("/edit?type=facilities&id=1").body());
        String otherToken = sessions.create("admin");
        SqliteWebSessionStore terminal = new SqliteWebSessionStore(database, clock, Duration.ofMinutes(30));
        terminal.initialize();
        SessionAdmin administration = new SessionAdmin(terminal, audit);
        String token = cookie.substring(cookie.indexOf('=') + 1);
        assertTrue(administration.list(admin).stream().anyMatch(info -> info.id().equals(token)));
        assertTrue(administration.revoke(token, admin));
        assertEditingBlocked(csrf);
        assertEquals(List.of("North", "NO"), service.read(ContentType.FACILITY, 1, admin).values());
        cookie = WebServerController.SESSION_COOKIE + "=" + otherToken;
        assertEquals(200, get("/edit?type=facilities&id=1").statusCode());
    }

    @Test
    void roleDemotionInCredentialStorageImmediatelyBlocksLoadedEditingForms() throws Exception {
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of());
        String csrf = csrf(get("/edit?type=facilities&id=1").body());
        accounts.createUser("supervisor");
        accounts.promote("admin", "supervisor");
        accounts.demote("supervisor", "admin");
        assertEquals(403, get("/new?type=facilities").statusCode());
        assertEquals(403, get("/edit?type=facilities&id=1").statusCode());
        assertEquals(403, post("/create", "type=facilities&name=Denied&abbreviation=NO&csrf=" + csrf).statusCode());
        assertEquals(403, post("/update", "type=facilities&id=1&name=Denied&abbreviation=NO&csrf=" + csrf).statusCode());
        assertEquals(List.of("North", "NO"), service.read(ContentType.FACILITY, 1, admin).values());
        assertEquals(1, service.list(ContentType.FACILITY, admin).size());
        assertFalse(audit.getAllEntries().stream().anyMatch(entry -> entry.getEventType() == AuditEventType.UPDATE));
    }

    @Test
    void missionBriefFormPreservesContextAndCreatesAnAttachedBrief() throws Exception {
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of());
        create(ContentType.AGENT, List.of("Ghost", "1990-01-01", "", "", "1"), Map.of());
        create(ContentType.MISSION, List.of("Nightfall", "Operation", "2026-11-23"),
                Map.of("facility_id", "1", "agent_id", "1"));
        assertTrue(get("/record?type=missions&id=1").body().contains("/new?type=briefs&amp;mission_id=1"));
        String form = get("/new?type=briefs&mission_id=1").body();
        assertTrue(form.contains("value=\"1\" selected>1. Nightfall (2026-11-23)</option>"));
        assertTrue(form.contains("href=\"/record?type=missions&amp;id=1\">Cancel"));
        HttpResponse<String> invalid = save("/create", ContentType.BRIEF,
                List.of("<Retained>", "2026-02-30", "Text"), Map.of("mission_id", "1"));
        assertEquals(400, invalid.statusCode());
        assertTrue(invalid.body().contains("&lt;Retained&gt;"));
        assertTrue(invalid.body().contains("value=\"1\" selected"));
        HttpResponse<String> saved = save("/create", ContentType.BRIEF,
                List.of("Gate report", "2026-11-23", "Text"), Map.of("mission_id", "1"));
        assertEquals(303, saved.statusCode());
        assertEquals("/record?type=missions&id=1", saved.headers().firstValue("Location").orElseThrow());
        assertEquals("Gate report", service.briefsFor(1, admin).getFirst().values().getFirst());
        assertEquals(1, service.missionOf(1, admin).orElseThrow().id());
    }

    @Test
    void linkedBriefRejectsInvalidMissionsCsrfAndReaders() throws Exception {
        for (String mission : List.of("0", "-1", "abc", "999")) {
            assertEquals(400, save("/create", ContentType.BRIEF,
                    List.of("Unstored", "2026-11-23", "Text"), Map.of("mission_id", mission)).statusCode());
        }
        assertEquals(404, get("/new?type=briefs&mission_id=999").statusCode());
        assertEquals(400, get("/new?type=briefs&mission_id=0").statusCode());
        assertEquals(400, get("/new?type=agents&mission_id=1").statusCode());
        assertEquals(400, post("/create", "type=briefs&mission_id=1&title=Denied&date=2026-11-23&text=Text&csrf=bad").statusCode());
        accounts.createUser("reader");
        cookie = WebServerController.SESSION_COOKIE + "=" + sessions.create("reader");
        assertEquals(403, get("/new?type=briefs&mission_id=1").statusCode());
        assertEquals(403, post("/create", "type=briefs&mission_id=1&title=Denied&date=2026-11-23&text=Text").statusCode());
        assertTrue(service.list(ContentType.BRIEF, admin).isEmpty());
    }

    @Test
    void editingALinkedBriefPreservesItsMissionAndAuditsOnlyTheBriefUpdate() throws Exception {
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of());
        create(ContentType.AGENT, List.of("Ghost", "1990-01-01", "", "", "1"), Map.of());
        service.addMission(List.of("Nightfall", "Operation", "2026-11-23"), 1, 1, admin);
        int briefId = service.addBrief(List.of("Original", "2026-11-23", "Original text"), 1, admin);
        List<String> updated = List.of("Revised", "2026-12-03", "Revised text\nSecond line");

        HttpResponse<String> response = save("/update", ContentType.BRIEF, updated,
                Map.of("id", Integer.toString(briefId)));

        assertEquals(303, response.statusCode());
        assertEquals("/record?type=briefs&id=" + briefId,
                response.headers().firstValue("Location").orElseThrow());
        SqliteContentService reopened = new SqliteContentService(database, audit, mock(FileHandler.class));
        assertEquals(List.of(new ContentEntry(briefId, updated)), reopened.briefsFor(1, admin));
        assertEquals(1, reopened.missionOf(briefId, admin).orElseThrow().id());
        assertEquals(1, audit.getAllEntries().stream().filter(entry ->
                entry.getEventType() == AuditEventType.UPDATE).count());
        assertTrue(audit.getAllEntries().stream().anyMatch(entry ->
                entry.getEventType() == AuditEventType.UPDATE
                        && entry.getContentType() == AuditContentType.BRIEF
                        && entry.getContentId() == briefId && entry.getUsername().equals("admin")));
    }

    @Test
    void failedLinkedBriefHttpSaveLeavesNoBriefOrCreateAuditAndCanBeRetried() throws Exception {
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of());
        create(ContentType.AGENT, List.of("Ghost", "1990-01-01", "", "", "1"), Map.of());
        service.addMission(List.of("Nightfall", "Operation", "2026-11-23"), 1, 1, admin);
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement()) {
            statement.execute("CREATE TRIGGER reject_brief_save BEFORE INSERT ON audit_log "
                    + "WHEN NEW.content_type = 'BRIEF' AND NEW.event_type = 'CREATE' "
                    + "BEGIN SELECT RAISE(ABORT, 'private database detail'); END");
        }
        HttpResponse<String> failed = save("/create", ContentType.BRIEF,
                List.of("Report", "2026-12-03", "Details"), Map.of("mission_id", "1"));
        assertEquals(500, failed.statusCode());
        assertFalse(failed.body().contains("private database detail"));
        assertTrue(service.list(ContentType.BRIEF, admin).isEmpty());
        assertTrue(audit.getAllEntries().stream().noneMatch(entry ->
                entry.getContentType() == AuditContentType.BRIEF
                        && entry.getEventType() == AuditEventType.CREATE));
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement()) {
            statement.execute("DROP TRIGGER reject_brief_save");
        }
        assertEquals(303, save("/create", ContentType.BRIEF,
                List.of("Report", "2026-12-03", "Details"), Map.of("mission_id", "1")).statusCode());
        assertEquals(1, service.briefsFor(1, admin).size());
    }

    @Test
    void linkedBriefSubmissionRejectsDuplicateMissionAndExpiredFormWithoutWriting() throws Exception {
        String csrf = csrf(get("/new?type=briefs").body());
        String fields = "type=briefs&title=Report&date=2026-12-03&text=Details&csrf=" + csrf;
        assertEquals(400, post("/create", fields + "&mission_id=1&mission_id=2").statusCode());
        clock.advance(Duration.ofMinutes(31));
        HttpResponse<String> expired = post("/create", fields + "&mission_id=1");
        assertEquals(303, expired.statusCode());
        assertEquals("/", expired.headers().firstValue("Location").orElseThrow());
        assertTrue(service.list(ContentType.BRIEF, admin).isEmpty());
        assertTrue(audit.getAllEntries().stream().noneMatch(entry ->
                entry.getContentType() == AuditContentType.BRIEF
                        && entry.getEventType() == AuditEventType.CREATE));
    }

    @Test
    void optionalBlankMissionKeepsOrdinaryBriefCreationWorking() throws Exception {
        assertEquals(303, save("/create", ContentType.BRIEF,
                List.of("Unlinked", "2026-11-23", "Text"), Map.of("mission_id", "")).statusCode());
        assertTrue(service.missionOf(1, admin).isEmpty());
    }

    @Test
    void missionBriefDownloadIsAnAuditedUtf8AttachmentScopedToTheMission() throws Exception {
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of());
        create(ContentType.AGENT, List.of("Ghost", "1990-01-01", "", "", "1"), Map.of());
        service.addMission(List.of("First", "Operation", "2026-11-23"), 1, 1, admin);
        service.addMission(List.of("Second", "Operation", "2026-11-23"), 1, 1, admin);
        int briefId = service.addBrief(List.of("Café", "2026-11-23", "Line\n\"quoted\" \\ 東京"), 1, admin);
        service.addBrief(List.of("Other mission", "2026-11-23", "Private to that export"), 2, admin);
        service.add(ContentType.BRIEF, List.of("Unlinked", "2026-11-23", "Omit"), admin);
        accounts.createUser("reader");
        cookie = WebServerController.SESSION_COOKIE + "=" + sessions.create("reader");
        String detail = get("/record?type=missions&id=1").body();
        assertTrue(detail.contains("/mission-briefs?mission_id=1"));
        assertFalse(detail.contains("Add brief"));
        long readsBefore = audit.getAllEntries().stream().filter(entry -> entry.getEventType() == AuditEventType.READ
                && entry.getContentType() == AuditContentType.BRIEF && entry.getContentId() == briefId).count();
        HttpResponse<String> download = get("/mission-briefs?mission_id=1");
        assertEquals(200, download.statusCode());
        assertEquals("application/json; charset=utf-8", download.headers().firstValue("Content-Type").orElseThrow());
        assertEquals("attachment; filename=\"mission-1-briefs.json\"",
                download.headers().firstValue("Content-Disposition").orElseThrow());
        assertEquals("no-store", download.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals("[{\"id\":" + briefId + ",\"mission_id\":1,\"title\":\"Café\",\"date\":\"2026-11-23\","
                + "\"text\":\"Line\\u000a\\\"quoted\\\" \\\\ 東京\"}]\n", download.body());
        assertEquals(readsBefore + 1, audit.getAllEntries().stream().filter(entry -> entry.getEventType() == AuditEventType.READ
                && entry.getContentType() == AuditContentType.BRIEF && entry.getContentId() == briefId).count());
        service.addMission(List.of("Empty", "Operation", "2026-11-23"), 1, 1, admin);
        assertEquals("[]\n", get("/mission-briefs?mission_id=3").body());
    }

    @Test
    void missionExportOrdersByBriefIdAfterReattachmentAndIncludesCurrentEdits() throws Exception {
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of());
        create(ContentType.AGENT, List.of("Ghost", "1990-01-01", "", "", "1"), Map.of());
        service.addMission(List.of("Nightfall", "Operation", "2026-11-23"), 1, 1, admin);
        service.add(ContentType.BRIEF, List.of("First", "2026-12-03", "Original"), admin);
        service.add(ContentType.BRIEF, List.of("Second", "2026-11-23", "Earlier date"), admin);
        List<ContentEntry> briefs = service.list(ContentType.BRIEF, admin);
        int firstId = briefs.getFirst().id();
        int secondId = briefs.getLast().id();
        service.attachBrief(1, secondId, admin);
        service.attachBrief(1, firstId, admin);
        assertEquals(303, save("/update", ContentType.BRIEF,
                List.of("Revised", "2026-12-03", "Current text"), Map.of("id", Integer.toString(firstId))).statusCode());
        accounts.createUser("reader");
        cookie = WebServerController.SESSION_COOKIE + "=" + sessions.create("reader");

        HttpResponse<String> download = get("/mission-briefs?mission_id=1");

        assertEquals(200, download.statusCode());
        assertEquals("[{\"id\":" + firstId + ",\"mission_id\":1,\"title\":\"Revised\","
                + "\"date\":\"2026-12-03\",\"text\":\"Current text\"},"
                + "{\"id\":" + secondId + ",\"mission_id\":1,\"title\":\"Second\","
                + "\"date\":\"2026-11-23\",\"text\":\"Earlier date\"}]\n", download.body());
        assertEquals(2, audit.getAllEntries().stream().filter(entry ->
                entry.getContentType() == AuditContentType.BRIEF
                        && entry.getEventType() == AuditEventType.READ
                        && entry.getUsername().equals("reader")).count());
    }

    @Test
    void failedExportReadAuditReturnsNoAttachmentAndRollsBackAllBriefReadEvents() throws Exception {
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of());
        create(ContentType.AGENT, List.of("Ghost", "1990-01-01", "", "", "1"), Map.of());
        service.addMission(List.of("Nightfall", "Operation", "2026-11-23"), 1, 1, admin);
        service.addBrief(List.of("First secret", "2026-12-03", "Private body"), 1, admin);
        int secondId = service.addBrief(List.of("Second secret", "2026-12-03", "Private body"), 1, admin);
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement()) {
            statement.execute("CREATE TRIGGER reject_export BEFORE INSERT ON audit_log "
                    + "WHEN NEW.content_type = 'BRIEF' AND NEW.event_type = 'READ' "
                    + "AND NEW.content_id = " + secondId
                    + " BEGIN SELECT RAISE(ABORT, 'private audit failure'); END");
        }

        HttpResponse<String> failed = get("/mission-briefs?mission_id=1");

        assertEquals(500, failed.statusCode());
        assertTrue(failed.headers().firstValue("Content-Disposition").isEmpty());
        assertFalse(failed.body().contains("First secret"));
        assertFalse(failed.body().contains("Private body"));
        assertFalse(failed.body().contains("private audit failure"));
        assertTrue(audit.getAllEntries().stream().noneMatch(entry ->
                entry.getContentType() == AuditContentType.BRIEF
                        && entry.getEventType() == AuditEventType.READ));
    }

    @Test
    void missionExportRejectsExpiredAndRevokedSessionsBeforeReadingBriefs() throws Exception {
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of());
        create(ContentType.AGENT, List.of("Ghost", "1990-01-01", "", "", "1"), Map.of());
        service.addMission(List.of("Nightfall", "Operation", "2026-11-23"), 1, 1, admin);
        service.addBrief(List.of("Private title", "2026-12-03", "Private body"), 1, admin);
        clock.advance(Duration.ofMinutes(31));
        HttpResponse<String> expired = get("/mission-briefs?mission_id=1");
        String token = sessions.create("admin");
        cookie = WebServerController.SESSION_COOKIE + "=" + token;
        SqliteWebSessionStore terminal = new SqliteWebSessionStore(database, clock, Duration.ofMinutes(30));
        terminal.initialize();
        terminal.invalidate(token);
        HttpResponse<String> revoked = get("/mission-briefs?mission_id=1");

        for (HttpResponse<String> denied : List.of(expired, revoked)) {
            assertEquals(303, denied.statusCode());
            assertEquals("/", denied.headers().firstValue("Location").orElseThrow());
            assertTrue(denied.headers().firstValue("Content-Disposition").isEmpty());
            assertFalse(denied.body().contains("Private body"));
        }
        assertTrue(audit.getAllEntries().stream().noneMatch(entry ->
                entry.getContentType() == AuditContentType.BRIEF
                        && entry.getEventType() == AuditEventType.READ));
    }

    @Test
    void missionBriefDownloadRejectsInvalidRequestsAndRequiresLogin() throws Exception {
        for (String query : List.of("", "?mission_id=0", "?mission_id=-1", "?mission_id=abc", "?mission_id=1&mission_id=2",
                "?mission_id=1%20OR%201=1", "?mission_id=1&extra=2")) {
            assertEquals(400, get("/mission-briefs" + query).statusCode());
        }
        assertEquals(404, get("/mission-briefs?mission_id=999").statusCode());
        assertEquals(405, post("/mission-briefs?mission_id=1", "").statusCode());
        cookie = "";
        HttpResponse<String> denied = get("/mission-briefs?mission_id=1");
        assertEquals(303, denied.statusCode());
        assertEquals("/", denied.headers().firstValue("Location").orElseThrow());
        assertFalse(denied.headers().firstValue("Content-Disposition").isPresent());
    }

    private void assertEditingBlocked(String csrf) throws Exception {
        for (ContentType type : ContentType.values()) {
            for (String route : List.of("/new?type=" + type.table, "/edit?type=" + type.table + "&id=1")) {
                HttpResponse<String> response = get(route);
                assertEquals(303, response.statusCode());
                assertEquals("/", response.headers().firstValue("Location").orElseThrow());
            }
        }
        for (String route : List.of("/create", "/update")) {
            HttpResponse<String> response = post(route, "type=facilities&id=1&name=Denied&abbreviation=NO&csrf=" + csrf);
            assertEquals(303, response.statusCode());
            assertEquals("/", response.headers().firstValue("Location").orElseThrow());
        }
        assertEquals(1, service.list(ContentType.FACILITY, admin).size());
    }

    @Test
    void blankCountryAllowsCreationWithoutCountriesAndPreservesAnExistingAssignmentOnEdit() throws Exception {
        assertTrue(service.list(ContentType.COUNTRY, admin).isEmpty());
        String blank = get("/new?type=facilities").body();
        assertTrue(blank.contains("<select id=\"country_id\" name=\"country_id\">"));
        assertTrue(blank.contains("<option value=\"\">Unassigned</option>"));
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of("country_id", ""));
        assertTrue(service.countryFor(1, admin).isEmpty());
        assertTrue(get("/record?type=facilities&id=1").body().contains("Unassigned"));
        assertEquals(303, save("/update", ContentType.FACILITY, List.of("South", "SO"),
                Map.of("id", "1", "country_id", "")).statusCode());
        assertTrue(service.countryFor(1, admin).isEmpty());

        create(ContentType.COUNTRY, List.of("France"), Map.of());
        assertEquals(303, save("/update", ContentType.FACILITY, List.of("South", "SO"),
                Map.of("id", "1", "country_id", "1")).statusCode());
        String edit = get("/edit?type=facilities&id=1").body();
        assertTrue(edit.contains("<option value=\"\">Keep current country</option>"));
        assertEquals(303, save("/update", ContentType.FACILITY, List.of("West", "WE"),
                Map.of("id", "1", "country_id", "")).statusCode());
        assertEquals(List.of("West", "WE"), service.read(ContentType.FACILITY, 1, admin).values());
        assertEquals(1, service.countryFor(1, admin).orElseThrow().id());
        assertEquals(1, audit.getAllEntries().stream().filter(entry -> entry.getEventType() == AuditEventType.CREATE
                && entry.getContentType() == AuditContentType.FACILITY).count());
        assertEquals(3, audit.getAllEntries().stream().filter(entry -> entry.getEventType() == AuditEventType.UPDATE
                && entry.getContentType() == AuditContentType.FACILITY).count());
    }

    @Test
    void facilityCountryFormsReassignAndReflectCountryRenamesWithoutPartialWrites() throws Exception {
        create(ContentType.COUNTRY, List.of("France"), Map.of());
        assertEquals(303, save("/create", ContentType.COUNTRY, List.of("Canada"), Map.of()).statusCode());
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of("country_id", "1"));
        String edit = get("/edit?type=facilities&id=1").body();
        assertTrue(edit.contains("value=\"1\" selected>1. France</option>"));
        assertTrue(edit.contains("value=\"2\">2. Canada</option>"));

        assertEquals(303, save("/update", ContentType.FACILITY, List.of("South", "SO"),
                Map.of("id", "1", "country_id", "2")).statusCode());
        assertEquals(2, service.countryFor(1, admin).orElseThrow().id());
        assertTrue(get("/edit?type=facilities&id=1").body().contains("value=\"2\" selected>2. Canada</option>"));
        assertEquals(303, save("/update", ContentType.COUNTRY, List.of("Renamed Canada"), Map.of("id", "2")).statusCode());
        String detail = get("/record?type=facilities&id=1").body();
        assertTrue(detail.contains("href=\"/record?type=countries&amp;id=2\">2. Renamed Canada</a>"));

        HttpResponse<String> invalid = save("/update", ContentType.FACILITY, List.of("<Unstored>", "NO"),
                Map.of("id", "1", "country_id", "999"));
        assertEquals(400, invalid.statusCode());
        assertTrue(invalid.body().contains("&lt;Unstored&gt;"));
        assertEquals(List.of("South", "SO"), service.read(ContentType.FACILITY, 1, admin).values());
        assertEquals(2, service.countryFor(1, admin).orElseThrow().id());
        assertEquals(1, audit.getAllEntries().stream().filter(entry -> entry.getEventType() == AuditEventType.UPDATE
                && entry.getContentType() == AuditContentType.FACILITY).count());
        SqliteContentService reopened = new SqliteContentService(database, audit, mock(FileHandler.class));
        assertEquals("Renamed Canada", reopened.countryFor(1, admin).orElseThrow().values().getFirst());
    }

    @Test
    void rejectedMissionEditsLeaveSelectorsAssignmentsAndHistoryUnchanged() throws Exception {
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of());
        create(ContentType.AGENT, List.of("Ghost", "1990-01-01", "", "", "1"), Map.of());
        List<String> original = List.of("Nightfall", "Watch the gate", "2026-12-04");
        create(ContentType.MISSION, original, Map.of("facility_id", "1", "agent_id", "1"));

        assertEquals(400, save("/update", ContentType.MISSION,
                List.of("", "Changed", "2026-12-04"),
                Map.of("id", "1", "rules", "MOSCOW", "status", "INACTIVE")).statusCode());
        assertEquals(MissionRules.LONDON, service.rulesFor(1, admin));
        assertEquals(MissionStatus.ACTIVE, service.missionStatusFor(1, admin));
        assertEquals(1, service.agentsFor(1, admin).size());
        assertTrue(service.missionHistoryFor(1, admin).getFirst().current());

        assertEquals(400, save("/update", ContentType.MISSION, original,
                Map.of("id", "1", "rules", "MOSCOW", "status", "BOGUS")).statusCode());
        assertEquals(MissionRules.LONDON, service.rulesFor(1, admin));
        assertEquals(original, service.read(ContentType.MISSION, 1, admin).values());
        assertEquals(0, audit.getAllEntries().stream()
                .filter(entry -> entry.getEventType() == AuditEventType.UPDATE).count());
    }

    @Test
    void databaseFailureRollsBackMissionSelectorsAndEndedAssignments() throws Exception {
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of());
        create(ContentType.AGENT, List.of("Ghost", "1990-01-01", "", "", "1"), Map.of());
        List<String> original = List.of("Nightfall", "Watch the gate", "2026-12-04");
        create(ContentType.MISSION, original, Map.of("facility_id", "1", "agent_id", "1"));
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement()) {
            statement.execute("CREATE TRIGGER reject_mission_edit BEFORE UPDATE OF title ON missions "
                    + "BEGIN SELECT RAISE(ABORT, 'private scalar failure'); END");
        }

        HttpResponse<String> response = save("/update", ContentType.MISSION,
                List.of("Changed", "Changed", "2026-12-05"),
                Map.of("id", "1", "rules", "MOSCOW", "status", "INACTIVE"));

        assertEquals(500, response.statusCode());
        assertFalse(response.body().contains("private scalar failure"));
        assertEquals(original, service.read(ContentType.MISSION, 1, admin).values());
        assertEquals(MissionRules.LONDON, service.rulesFor(1, admin));
        assertEquals(MissionStatus.ACTIVE, service.missionStatusFor(1, admin));
        assertEquals(1, service.agentsFor(1, admin).size());
        assertTrue(service.missionHistoryFor(1, admin).getFirst().current());
        assertEquals(0, audit.getAllEntries().stream()
                .filter(entry -> entry.getEventType() == AuditEventType.UPDATE).count());
    }

    @Test
    void successfulMissionSelectorEditRecordsOneUpdateAndPersistsEverything() throws Exception {
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of());
        create(ContentType.AGENT, List.of("Ghost", "1990-01-01", "", "", "1"), Map.of());
        create(ContentType.MISSION, List.of("Nightfall", "Watch the gate", "2026-12-04"),
                Map.of("facility_id", "1", "agent_id", "1"));
        List<String> changed = List.of("Daybreak", "Changed", "2026-12-05");

        assertEquals(303, save("/update", ContentType.MISSION, changed,
                Map.of("id", "1", "rules", "MOSCOW", "status", "INACTIVE")).statusCode());

        SqliteContentService reopened = new SqliteContentService(database, audit, mock(FileHandler.class));
        reopened.initialize();
        assertEquals(changed, reopened.read(ContentType.MISSION, 1, admin).values());
        assertEquals(MissionRules.MOSCOW, reopened.rulesFor(1, admin));
        assertEquals(MissionStatus.INACTIVE, reopened.missionStatusFor(1, admin));
        assertTrue(reopened.agentsFor(1, admin).isEmpty());
        assertFalse(reopened.missionHistoryFor(1, admin).getFirst().current());
        assertEquals(1, audit.getAllEntries().stream()
                .filter(entry -> entry.getEventType() == AuditEventType.UPDATE).count());
    }

    @Test
    void agentSelectorEditsRollBackOnStorageFailureAndCommitOneAuditOnSuccess() throws Exception {
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of());
        List<String> original = List.of("Ghost", "1990-01-01", "", "", "1");
        create(ContentType.AGENT, original, Map.of());
        service.add(ContentType.AGENT, List.of("Backup", "1991-01-01", "", "", "1"), admin);
        create(ContentType.MISSION, List.of("Nightfall", "Watch the gate", "2026-12-04"),
                Map.of("facility_id", "1", "agent_id", "1"));
        service.assignAgent(1, 2, admin);
        long before = audit.getAllEntries().stream()
                .filter(entry -> entry.getEventType() == AuditEventType.UPDATE).count();
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement()) {
            statement.execute("CREATE TRIGGER reject_agent_edit BEFORE UPDATE OF name ON agents "
                    + "BEGIN SELECT RAISE(ABORT, 'private agent failure'); END");
        }
        List<String> changed = List.of("Former Ghost", "1990-01-01", "", "Updated", "1");

        HttpResponse<String> response = save("/update", ContentType.AGENT, changed,
                Map.of("id", "1", "status", "INACTIVE"));

        assertEquals(500, response.statusCode());
        assertFalse(response.body().contains("private agent failure"));
        assertEquals(original, service.read(ContentType.AGENT, 1, admin).values());
        assertEquals(AgentStatus.ACTIVE, service.agentStatusFor(1, admin));
        assertEquals(2, service.agentsFor(1, admin).size());
        assertTrue(service.missionHistoryFor(1, admin).getFirst().current());
        assertEquals(before, audit.getAllEntries().stream()
                .filter(entry -> entry.getEventType() == AuditEventType.UPDATE).count());
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement()) {
            statement.execute("DROP TRIGGER reject_agent_edit");
        }

        assertEquals(303, save("/update", ContentType.AGENT, changed,
                Map.of("id", "1", "status", "INACTIVE")).statusCode());
        assertEquals(changed, service.read(ContentType.AGENT, 1, admin).values());
        assertEquals(AgentStatus.INACTIVE, service.agentStatusFor(1, admin));
        assertTrue(service.missionsFor(1, admin).isEmpty());
        assertFalse(service.missionHistoryFor(1, admin).getFirst().current());
        assertEquals(before + 1, audit.getAllEntries().stream()
                .filter(entry -> entry.getEventType() == AuditEventType.UPDATE).count());
    }

    @Test
    void auditFailureRollsBackOrdinaryWritesAndMissionRelationships() throws Exception {
        create(ContentType.FACILITY, List.of("North", "NO"), Map.of());
        create(ContentType.AGENT, List.of("Ghost", "1990-01-01", "", "", "1"), Map.of());
        create(ContentType.COUNTRY, List.of("France"), Map.of());
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement()) {
            statement.execute("CREATE TRIGGER reject_writes BEFORE INSERT ON audit_log "
                    + "WHEN NEW.event_type IN ('CREATE', 'UPDATE') BEGIN SELECT RAISE(ABORT, 'private audit failure'); END");
        }
        assertEquals(500, save("/create", ContentType.BRIEF, List.of("Unstored", "2026-11-19", "Text"), Map.of()).statusCode());
        HttpResponse<String> mission = save("/create", ContentType.MISSION,
                List.of("Unstored", "Text", "2026-11-19"), Map.of("facility_id", "1", "agent_id", "1"));
        assertEquals(500, mission.statusCode());
        assertFalse(mission.body().contains("private audit failure"));
        assertEquals(500, save("/update", ContentType.FACILITY, List.of("Unstored", "NO"), Map.of("id", "1")).statusCode());
        assertEquals(500, save("/create", ContentType.FACILITY, List.of("Unstored", "NO"),
                Map.of("country_id", "1")).statusCode());
        assertEquals(500, save("/update", ContentType.FACILITY, List.of("Unstored", "NO"),
                Map.of("id", "1", "country_id", "1")).statusCode());
        assertEquals(500, save("/update", ContentType.COUNTRY, List.of("Unstored"), Map.of("id", "1")).statusCode());
        assertEquals(List.of("France"), service.read(ContentType.COUNTRY, 1, admin).values());
        assertTrue(service.countryFor(1, admin).isEmpty());
        assertEquals(1, service.list(ContentType.FACILITY, admin).size());
        assertEquals("North", service.read(ContentType.FACILITY, 1, admin).values().getFirst());
        assertTrue(service.list(ContentType.BRIEF, admin).isEmpty());
        assertTrue(service.list(ContentType.MISSION, admin).isEmpty());
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement()) {
            for (String table : List.of("mission_facilities", "mission_agents")) {
                try (var result = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
                    assertTrue(result.next());
                    assertEquals(0, result.getInt(1));
                }
            }
        }
    }

    private void create(ContentType type, List<String> values, Map<String, String> relationships) throws Exception {
        HttpResponse<String> response = save("/create", type, values, relationships);
        assertEquals(303, response.statusCode(), response.body());
        assertEquals("/content?type=" + type.table, response.headers().firstValue("Location").orElseThrow());
        assertEquals(values, service.read(type, 1, admin).values());
    }

    private HttpResponse<String> save(String path, ContentType type, List<String> values, Map<String, String> extras)
            throws Exception {
        String page = get("/new?type=" + type.table).body();
        Map<String, String> fields = new LinkedHashMap<>(extras);
        fields.put("csrf", csrf(page));
        fields.put("type", type.table);
        for (int index = 0; index < values.size(); index++) {
            fields.put(type.fields.get(index), values.get(index));
        }
        List<String> encoded = new ArrayList<>();
        fields.forEach((key, value) -> encoded.add(key + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8)));
        return post(path, String.join("&", encoded));
    }

    private static String csrf(String page) {
        var matcher = Pattern.compile("name=\"csrf\" value=\"([^\"]+)\"").matcher(page);
        assertTrue(matcher.find());
        return matcher.group(1);
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(base + path)).header("Cookie", cookie)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(base + path)).header("Cookie", cookie).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
