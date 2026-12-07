package model;

import controller.ContentController;
import controller.HttpWebServer;
import controller.InMemoryWebSessionStore;
import controller.StoredWebAuthentication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Feature i end to end: upload form, disk storage, display, serving and the guards around them. */
class HttpWebPortraitSqliteTest {
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 9, 9};
    private static final String BOUNDARY = "----TopSecretBoundary7Ma4";

    @TempDir Path temporary;

    private Path portraits;
    private HttpWebServer server;
    private String base;
    private HttpClient admin;
    private HttpClient reader;

    @BeforeEach
    void start() throws Exception {
        Path database = temporary.resolve("missions.db");
        portraits = temporary.resolve("data").resolve("portraits");
        FileHandler files = new FileHandlerImpl();
        SqliteAuditLogRepository audit = new SqliteAuditLogRepository(database);
        audit.initialize();
        SqliteContentService content = new SqliteContentService(database, audit, mock(FileHandler.class));
        content.initialize();
        AuthenticationService auth = new AuthenticationService(new FileCredentialStore(
                temporary.resolve("credentials.cip"), files, new SubstitutionCipher(files), "key.txt"));
        auth.createCredentials("admin", "Secret1");
        auth.createUser("reader");
        auth.setInitialPassword("reader", "Reader1", "Reader1");
        Session adminSession = auth.sessionFor("admin");
        content.add(ContentType.FACILITY, List.of("Langley Annex", "LGA"), adminSession);
        content.add(ContentType.AGENT, List.of("Cardinal", "1931-02-14", "", "Langley.", "1"), adminSession);
        content.add(ContentType.AGENT, List.of("Nightjar", "1940-06-01", "", "Berlin.", "1"), adminSession);

        server = new HttpWebServer(new StoredWebAuthentication(auth), new InMemoryWebSessionStore(),
                new ContentController(content, auth), new InetSocketAddress("localhost", 0),
                null, new PortraitStore(portraits));
        server.start();
        base = "http://localhost:" + server.address().getPort();
        admin = login("admin", "Secret1");
        reader = login("reader", "Reader1");
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    void anAdministratorUploadsAndEveryReaderSeesAndLoadsThePortrait() throws Exception {
        assertFalse(text(admin, "/record?type=agents&id=1").contains("<img"));
        assertTrue(text(admin, "/record?type=agents&id=1").contains("href=\"/portrait/new?agent_id=1\""));

        HttpResponse<String> form = get(admin, "/portrait/new?agent_id=1");
        assertEquals(200, form.statusCode());
        assertTrue(form.body().contains("enctype=\"multipart/form-data\""), form.body());
        assertTrue(form.body().contains("type=\"file\""), form.body());

        HttpResponse<String> saved = upload(admin, csrf(admin), "1", "me.png", PNG);
        assertEquals(303, saved.statusCode());
        assertEquals("/record?type=agents&id=1", saved.headers().firstValue("Location").orElseThrow());

        String page = text(reader, "/record?type=agents&id=1");
        assertTrue(page.contains("<img class=\"portrait\" src=\"/portrait?id=1\""), page);
        assertFalse(page.contains("/portrait/new"), "a reader gets no upload link");

        HttpResponse<byte[]> image = client(reader, "/portrait?id=1");
        assertEquals(200, image.statusCode());
        assertEquals("image/png", image.headers().firstValue("Content-Type").orElseThrow());
        assertArrayEquals(PNG, image.body());
        assertEquals(1, storedFiles());
    }

    @Test
    void replacingAPortraitDeletesTheOldFile() throws Exception {
        upload(admin, csrf(admin), "1", "a.png", PNG);
        upload(admin, csrf(admin), "1", "b.jpg", JPEG);

        assertEquals(1, storedFiles());
        assertEquals("image/jpeg", client(reader, "/portrait?id=1").headers().firstValue("Content-Type").orElseThrow());
    }

    @Test
    void aNonImageIsRefusedWithAMessageAndNothingIsWritten() throws Exception {
        HttpResponse<String> response = upload(admin, csrf(admin), "1", "evil.png",
                "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8));

        assertEquals(400, response.statusCode());
        assertTrue(response.body().contains("Only PNG and JPEG"), response.body());
        assertEquals(0, storedFiles());
        assertEquals(404, client(reader, "/portrait?id=1").statusCode());
    }

    @Test
    void anOversizeImageIsRefused() throws Exception {
        byte[] big = new byte[PortraitStore.MAX_BYTES + 1];
        System.arraycopy(PNG, 0, big, 0, PNG.length);

        HttpResponse<String> response = upload(admin, csrf(admin), "1", "big.png", big);

        assertEquals(400, response.statusCode());
        assertEquals(0, storedFiles());
    }

    @Test
    void theBrowsersFileNameIsNeverUsedToChooseWhereTheFileGoes() throws Exception {
        assertEquals(303, upload(admin, csrf(admin), "1", "../../evil.png", PNG).statusCode());

        try (Stream<Path> all = Files.walk(temporary)) {
            assertTrue(all.noneMatch(path -> path.getFileName().toString().equals("evil.png")));
        }
        assertEquals(1, storedFiles());
    }

    @Test
    void aMissingOrWrongTokenAndMalformedFormsAreRefused() throws Exception {
        assertEquals(400, upload(admin, "wrong", "1", "a.png", PNG).statusCode());
        assertEquals(400, upload(admin, csrf(admin), "0", "a.png", PNG).statusCode());
        assertEquals(404, upload(admin, csrf(admin), "99", "a.png", PNG).statusCode());
        assertEquals(400, send(admin, "POST", "/portrait/upload", "multipart/form-data; boundary=" + BOUNDARY,
                ("--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"extra\"\r\n\r\nx\r\n--"
                        + BOUNDARY + "--\r\n").getBytes(StandardCharsets.UTF_8)).statusCode());
        assertEquals(400, send(admin, "POST", "/portrait/upload", "application/x-www-form-urlencoded",
                "agent_id=1".getBytes(StandardCharsets.UTF_8)).statusCode());
        assertEquals(0, storedFiles());
    }

    @Test
    void aReaderCannotOpenTheFormOrUpload() throws Exception {
        assertEquals(403, get(reader, "/portrait/new?agent_id=1").statusCode());
        assertEquals(403, upload(reader, csrf(admin), "1", "a.png", PNG).statusCode());
        assertEquals(0, storedFiles());
    }

    @Test
    void aSignedOutVisitorIsSentToTheLogin() throws Exception {
        HttpClient anonymous = HttpClient.newHttpClient();

        assertEquals(303, get(anonymous, "/portrait?id=1").statusCode());
        assertEquals(303, get(anonymous, "/portrait/new?agent_id=1").statusCode());
    }

    @Test
    void unknownAgentsMissingPortraitsAndWrongMethodsAreAnswered() throws Exception {
        assertEquals(404, get(admin, "/portrait?id=99").statusCode());
        assertEquals(404, get(admin, "/portrait?id=2").statusCode());
        assertEquals(404, get(admin, "/portrait/new?agent_id=99").statusCode());
        assertEquals(404, get(admin, "/portrait/other").statusCode());
        assertEquals(405, send(admin, "POST", "/portrait?id=1", "text/plain", new byte[0]).statusCode());
        assertEquals(405, get(admin, "/portrait/upload").statusCode());
        assertEquals(400, get(admin, "/portrait?id=abc").statusCode());
    }

    @Test
    void thePolicyNowAllowsSameOriginImagesAndNothingElseNew() throws Exception {
        String policy = get(admin, "/menu").headers().firstValue("Content-Security-Policy").orElseThrow();

        assertTrue(policy.contains("default-src 'none'"), policy);
        assertTrue(policy.contains("img-src 'self'"), policy);
        assertFalse(policy.contains("script-src"), policy);
    }

    /* ---- helpers ---- */

    private HttpClient login(String user, String password) throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        HttpResponse<String> response = client.send(HttpRequest.newBuilder(URI.create(base + "/login"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("username=" + user + "&password=" + password)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(303, response.statusCode());
        return client;
    }

    private HttpResponse<String> get(HttpClient client, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<byte[]> client(HttpClient client, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());
    }

    private String text(HttpClient client, String path) throws Exception {
        return get(client, path).body();
    }

    private String csrf(HttpClient client) throws Exception {
        Matcher matcher = Pattern.compile("name=\"csrf\" value=\"([0-9a-f]+)\"")
                .matcher(text(admin, "/portrait/new?agent_id=1"));
        assertTrue(matcher.find());
        return matcher.group(1);
    }

    private HttpResponse<String> send(HttpClient client, String method, String path, String type, byte[] body)
            throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", type)
                .method(method, HttpRequest.BodyPublishers.ofByteArray(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> upload(HttpClient client, String csrf, String agentId, String filename,
                                        byte[] file) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(out, "--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"csrf\"\r\n\r\n" + csrf + "\r\n");
        write(out, "--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"agent_id\"\r\n\r\n"
                + agentId + "\r\n");
        write(out, "--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"portrait\"; filename=\""
                + filename + "\"\r\nContent-Type: application/octet-stream\r\n\r\n");
        out.write(file);
        write(out, "\r\n--" + BOUNDARY + "--\r\n");
        return send(client, "POST", "/portrait/upload", "multipart/form-data; boundary=" + BOUNDARY,
                out.toByteArray());
    }

    private static void write(ByteArrayOutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
    }

    private long storedFiles() throws IOException {
        if (!Files.isDirectory(portraits)) {
            return 0;
        }
        try (Stream<Path> files = Files.list(portraits)) {
            return files.count();
        }
    }
}
