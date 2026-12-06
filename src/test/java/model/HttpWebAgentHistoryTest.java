package model;

import controller.ContentController;
import controller.HttpWebServer;
import controller.InMemoryWebSessionStore;
import controller.StoredWebAuthentication;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** Feature h over HTTP: an agent's page lists every mission, current or ended. */
class HttpWebAgentHistoryTest {

    @TempDir Path temporary;

    @Test
    void anAgentPageListsCurrentAndEndedMissions() throws Exception {
        Path database = temporary.resolve("missions.db");
        FileHandler files = new FileHandlerImpl();
        SqliteAuditLogRepository audit = new SqliteAuditLogRepository(database);
        audit.initialize();
        SqliteContentService content =
                new SqliteContentService(database, audit, mock(FileHandler.class));
        content.initialize();
        AuthenticationService auth = new AuthenticationService(new FileCredentialStore(
                temporary.resolve("credentials.cip"), files, new SubstitutionCipher(files), "key.txt"));
        auth.createCredentials("admin", "Secret1");
        Session admin = auth.sessionFor("admin");

        content.add(ContentType.FACILITY, List.of("Langley Annex", "LGA"), admin);
        content.add(ContentType.AGENT,
                List.of("Cardinal", "1931-02-14", "", "Langley.", "1"), admin);
        content.add(ContentType.AGENT,
                List.of("Nightjar", "1940-06-01", "", "Berlin.", "1"), admin);
        // Cardinal (agent 1) starts the mission; Nightjar (agent 2) joins and is then stood down
        content.addMission(
                List.of("Operation Nightfall", "Watch the north gate.", "2026-11-05"), 1, 1, admin);
        content.assignAgent(1, 2, admin);
        content.setAgentStatus(2, AgentStatus.INACTIVE, admin);

        HttpClient client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        try (HttpWebServer server = new HttpWebServer(new StoredWebAuthentication(auth),
                new InMemoryWebSessionStore(), new ContentController(content, auth),
                new InetSocketAddress("localhost", 0))) {
            server.start();
            String base = "http://localhost:" + server.address().getPort();
            assertEquals(303, post(client, base + "/login", "username=admin&password=Secret1").statusCode());

            // Cardinal is still on the mission: the entry is open
            String cardinal = get(client, base + "/record?type=agents&id=1").body();
            assertTrue(cardinal.contains("mission history"), cardinal);
            assertTrue(cardinal.contains(
                    "href=\"/record?type=missions&amp;id=1\">1. Operation Nightfall ("), cardinal);
            assertTrue(cardinal.contains("to present)"), cardinal);

            // Nightjar was stood down: the entry is kept but ended, and no mission is current
            String nightjar = get(client, base + "/record?type=agents&id=2").body();
            assertTrue(nightjar.contains("mission history"), nightjar);
            assertTrue(nightjar.contains("1. Operation Nightfall ("), nightjar);
            assertFalse(nightjar.contains("to present)"), nightjar);
        }
    }

    private HttpResponse<String> get(HttpClient client, String url) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(HttpClient client, String url, String body) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }
}