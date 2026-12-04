package model;

import controller.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.net.*;
import java.net.http.*;
import java.nio.file.Path;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class HttpWebServerSqliteContentServiceTest {
    @TempDir
    Path temporary;

    @Test
    void realCredentialsSeededSqliteReadsRolesAndAuditWorkOverHttp() throws Exception {
        Path database = temporary.resolve("missions.db");
        FileHandler files = new FileHandlerImpl();
        new SqliteMissionRepository(files, database, "mission_briefs.tsv").initialize();
        SqliteAuditLogRepository audit = new SqliteAuditLogRepository(database);
        audit.initialize();
        SqliteContentService content = new SqliteContentService(database, audit);
        content.initialize();
        AuthenticationService auth = new AuthenticationService(new FileCredentialStore(temporary.resolve("credentials.cip"),
                files, new SubstitutionCipher(files), "key.txt"));
        auth.createCredentials("admin", "Secret1");
        auth.createUser("Ghost");
        auth.setInitialPassword("Ghost", "Ghost1", "Ghost1");
        HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        try (HttpWebServer server = new HttpWebServer(new StoredWebAuthentication(auth), new InMemoryWebSessionStore(),
                new ContentController(content, auth), new InetSocketAddress("localhost", 0))) {
            server.start();
            String base = "http://localhost:" + server.address().getPort();
            assertEquals(303, post(client, base + "/login", "username=admin&password=Secret1").statusCode());
            for (String type : List.of("briefs", "agents", "facilities", "missions", "countries")) {
                HttpResponse<String> response = get(client, base + "/content?type=" + type);
                assertEquals(200, response.statusCode());
                assertTrue(response.body().contains("/record?type=" + type + "&amp;id="));
            }
            assertTrue(get(client, base + "/content?type=agents").body().contains("Ghost"));
            assertEquals(200, get(client, base + "/record?type=briefs&id=1").statusCode());
            assertEquals(404, get(client, base + "/record?type=briefs&id=2147483647").statusCode());
            assertEquals(200, get(client, base + "/audit").statusCode());
            assertTrue(audit.getAllEntries().stream().anyMatch(entry -> entry.getUsername().equals("admin")
                    && entry.getEventType() == AuditEventType.READ));
            assertEquals(400, get(client, base + "/audit?sort=sideways").statusCode());
            assertEquals(200, get(client, base + "/audit?username=admin&sort=asc").statusCode());
            int originalSize = content.list(ContentType.AGENT, auth.sessionFor("admin")).size();
            assertEquals(405, post(client, base + "/content?type=agents", "action=add&name=intruder").statusCode());
            assertEquals(originalSize, content.list(ContentType.AGENT, auth.sessionFor("admin")).size());
            assertEquals(303, post(client, base + "/logout", "").statusCode());
            assertEquals(303, post(client, base + "/login", "username=Ghost&password=Ghost1").statusCode());
            assertEquals(403, get(client, base + "/audit").statusCode());
            assertEquals(403, get(client, base + "/audit?username=admin&sort=asc").statusCode());
            auth.promote("admin", "Ghost");
            assertEquals(200, get(client, base + "/audit").statusCode());
            auth.demote("admin", "Ghost");
            assertEquals(403, get(client, base + "/audit").statusCode());
        }
    }

    @Test
    void aFacilityShowsItsCountryByNameAndAnAdministratorChangesIt() throws Exception {
        Path database = temporary.resolve("missions.db");
        FileHandler files = new FileHandlerImpl();
        SqliteAuditLogRepository audit = new SqliteAuditLogRepository(database);
        audit.initialize();
        SqliteContentService content = new SqliteContentService(database, audit);
        content.initialize();
        AuthenticationService auth = new AuthenticationService(new FileCredentialStore(
                temporary.resolve("credentials.cip"), files, new SubstitutionCipher(files), "key.txt"));
        auth.createCredentials("admin", "Secret1");
        Session admin = auth.sessionFor("admin");

        // The supplied list is imported at initialization, not invented here.
        List<ContentEntry> countries = content.list(ContentType.COUNTRY, admin);
        assertTrue(countries.size() > 100, "expected the supplied country list to be imported");
        int france = idOf(countries, "France");
        int albania = idOf(countries, "Albania");

        HttpClient client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        try (HttpWebServer server = new HttpWebServer(new StoredWebAuthentication(auth),
                new InMemoryWebSessionStore(), new ContentController(content, auth),
                new InetSocketAddress("localhost", 0))) {
            server.start();
            String base = "http://localhost:" + server.address().getPort();
            assertEquals(303, post(client, base + "/login", "username=admin&password=Secret1").statusCode());

            // The new-facility form offers the countries as a select.
            String form = get(client, base + "/new?type=facilities").body();
            assertTrue(form.contains("name=\"country_id\""), form);
            assertTrue(form.contains("France"), "the country options should be listed");

            int created = create(client, base, "name=Blackwood+Annex&abbreviation=BWA&country_id=" + france);

            // Viewing the facility shows the country by name, never its identifier.
            String record = get(client, base + "/record?type=facilities&id=" + created).body();
            assertTrue(record.contains("France"), record);
            assertTrue(record.contains("country"), record);
            assertFalse(record.contains(">" + france + "<"), "the raw country id should not be displayed");

            // The edit form preselects the country the facility currently has.
            String edit = get(client, base + "/edit?type=facilities&id=" + created).body();
            assertTrue(edit.contains("value=\"" + france + "\" selected"), edit);

            // Changing the country reassigns the facility.
            String csrf = csrf(get(client, base + "/edit?type=facilities&id=" + created).body());
            assertEquals(303, post(client, base + "/update", "type=facilities&id=" + created
                    + "&csrf=" + csrf + "&name=Blackwood+Annex&abbreviation=BWA&country_id="
                    + albania).statusCode());
            assertEquals("Albania",
                    content.countryFor(created, admin).orElseThrow().values().get(0));
            assertTrue(get(client, base + "/record?type=facilities&id=" + created).body()
                    .contains("Albania"));

            // Renaming the country shows through at the facility, because the
            // facility reads it through the key rather than storing a copy.
            String countryCsrf = csrf(get(client, base + "/edit?type=countries&id=" + albania).body());
            assertEquals(303, post(client, base + "/update", "type=countries&id=" + albania
                    + "&csrf=" + countryCsrf + "&name=Republic+of+Albania").statusCode());
            assertTrue(get(client, base + "/record?type=facilities&id=" + created).body()
                    .contains("Republic of Albania"));

            // A facility predating the country column reads as unassigned.
            content.add(ContentType.FACILITY, List.of("Older Site", "OLD"), admin);
            int older = content.list(ContentType.FACILITY, admin).stream()
                    .filter(entry -> entry.values().get(0).equals("Older Site"))
                    .findFirst().orElseThrow().id();
            assertTrue(get(client, base + "/record?type=facilities&id=" + older).body()
                    .contains("Unassigned"));
        }
    }

    @Test
    void missionRulesAndBothStatusesAreShownAndChangedOverHttp() throws Exception {
        Path database = temporary.resolve("missions.db");
        FileHandler files = new FileHandlerImpl();
        SqliteAuditLogRepository audit = new SqliteAuditLogRepository(database);
        audit.initialize();
        SqliteContentService content = new SqliteContentService(database, audit, files);
        content.initialize();
        AuthenticationService auth = new AuthenticationService(new FileCredentialStore(
                temporary.resolve("credentials.cip"), files, new SubstitutionCipher(files), "key.txt"));
        auth.createCredentials("admin", "Secret1");
        Session admin = auth.sessionFor("admin");
        content.add(ContentType.FACILITY, List.of("Blackwood Annex", "BWA"), admin);
        content.add(ContentType.AGENT, List.of("Cardinal", "1931-02-14", "", "Langley.", "1"), admin);
        content.add(ContentType.AGENT, List.of("Nightjar", "1940-06-01", "", "Berlin.", "1"), admin);
        int mission = content.addMission(
                List.of("Operation Nightfall", "Watch the gate.", "2026-12-04"), 1, 1, admin);

        HttpClient client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        try (HttpWebServer server = new HttpWebServer(new StoredWebAuthentication(auth),
                new InMemoryWebSessionStore(), new ContentController(content, auth),
                new InetSocketAddress("localhost", 0))) {
            server.start();
            String base = "http://localhost:" + server.address().getPort();
            assertEquals(303, post(client, base + "/login", "username=admin&password=Secret1").statusCode());

            // The detail page shows the stored values by their labels.
            String detail = get(client, base + "/record?type=missions&id=" + mission).body();
            assertTrue(detail.contains("London Rules"), detail);
            assertTrue(detail.contains("<th scope=\"row\">rules</th>"), detail);
            assertTrue(detail.contains("<th scope=\"row\">status</th>"), detail);

            // The edit form offers both selects with the current value chosen.
            String form = get(client, base + "/edit?type=missions&id=" + mission).body();
            assertTrue(form.contains("name=\"rules\""), form);
            assertTrue(form.contains("name=\"status\""), form);
            assertTrue(form.contains("value=\"LONDON\" selected"), form);
            assertTrue(form.contains("value=\"ACTIVE\" selected"), form);

            // Changing both is saved.
            String token = csrf(form);
            assertEquals(303, post(client, base + "/update", "type=missions&id=" + mission
                    + "&csrf=" + token + "&title=Operation+Nightfall&brief=Watch+the+gate."
                    + "&date=2026-12-04&rules=MOSCOW&status=INACTIVE").statusCode());
            assertEquals(MissionRules.MOSCOW, content.rulesFor(mission, admin));
            assertEquals(MissionStatus.INACTIVE, content.missionStatusFor(mission, admin));
            assertTrue(get(client, base + "/record?type=missions&id=" + mission).body()
                    .contains("Moscow Rules"));

            // An inactive mission keeps its agent and still takes a brief.
            assertEquals(1, content.agentsFor(mission, admin).size());
            assertThrows(ProgramControlException.class, () -> content.assignAgent(mission, 2, admin));

            // A value outside the type is refused and nothing is stored.
            String again = get(client, base + "/edit?type=missions&id=" + mission).body();
            assertEquals(400, post(client, base + "/update", "type=missions&id=" + mission
                    + "&csrf=" + csrf(again) + "&title=Operation+Nightfall&brief=Watch+the+gate."
                    + "&date=2026-12-04&rules=BERLIN&status=ACTIVE").statusCode());
            assertEquals(MissionRules.MOSCOW, content.rulesFor(mission, admin));
            assertEquals(MissionStatus.INACTIVE, content.missionStatusFor(mission, admin));

            // A bogus status is refused for either type, the same as bogus rules.
            String third = get(client, base + "/edit?type=missions&id=" + mission).body();
            assertEquals(400, post(client, base + "/update", "type=missions&id=" + mission
                    + "&csrf=" + csrf(third) + "&title=Operation+Nightfall&brief=Watch+the+gate."
                    + "&date=2026-12-04&rules=MOSCOW&status=PAUSED").statusCode());
            assertEquals(MissionStatus.INACTIVE, content.missionStatusFor(mission, admin));

            String nightjar = get(client, base + "/edit?type=agents&id=2").body();
            assertEquals(400, post(client, base + "/update", "type=agents&id=2&csrf="
                    + csrf(nightjar) + "&name=Nightjar&date_of_birth=1940-06-01"
                    + "&date_of_death=&notes=Berlin.&facility_id=1&status=RETIRED").statusCode());
            assertEquals(AgentStatus.ACTIVE, content.agentStatusFor(2, admin));

            // An agent's status is shown and changed the same way.
            String agent = get(client, base + "/record?type=agents&id=2").body();
            assertTrue(agent.contains("<th scope=\"row\">status</th>"), agent);
            assertTrue(agent.contains("Active"), agent);
            String agentForm = get(client, base + "/edit?type=agents&id=2").body();
            assertTrue(agentForm.contains("value=\"ACTIVE\" selected"), agentForm);
            assertEquals(303, post(client, base + "/update", "type=agents&id=2&csrf="
                    + csrf(agentForm) + "&name=Nightjar&date_of_birth=1940-06-01"
                    + "&date_of_death=&notes=Berlin.&facility_id=1&status=DEAD").statusCode());
            assertEquals(AgentStatus.DEAD, content.agentStatusFor(2, admin));

            // The only agent of a mission cannot be stood down through the form.
            String cardinal = get(client, base + "/edit?type=agents&id=1").body();
            assertEquals(400, post(client, base + "/update", "type=agents&id=1&csrf="
                    + csrf(cardinal) + "&name=Cardinal&date_of_birth=1931-02-14"
                    + "&date_of_death=&notes=Langley.&facility_id=1&status=DEAD").statusCode());
            assertEquals(AgentStatus.ACTIVE, content.agentStatusFor(1, admin));
            assertEquals(1, content.agentsFor(mission, admin).size());
        }
    }

    private int create(HttpClient client, String base, String body) throws Exception {
        String csrf = csrf(get(client, base + "/new?type=facilities").body());
        HttpResponse<String> response = post(client, base + "/create",
                "type=facilities&csrf=" + csrf + "&" + body);
        assertEquals(303, response.statusCode(), response.body());
        String page = get(client, base + "/content?type=facilities").body();
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("id=(\\d+)\"").matcher(page);
        int last = 0;
        while (matcher.find()) {
            last = Math.max(last, Integer.parseInt(matcher.group(1)));
        }
        return last;
    }

    private static String csrf(String page) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("name=\"csrf\" value=\"([^\"]+)\"").matcher(page);
        assertTrue(matcher.find(), "the form should carry a CSRF token");
        return matcher.group(1);
    }

    private static int idOf(List<ContentEntry> entries, String name) {
        return entries.stream().filter(entry -> entry.values().get(0).equals(name))
                .findFirst().orElseThrow().id();
    }

    private HttpResponse<String> get(HttpClient client, String url) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(HttpClient client, String url, String body) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }
}
