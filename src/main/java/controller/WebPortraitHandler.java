package controller;

import com.sun.net.httpserver.HttpExchange;
import model.ContentEntry;
import model.ContentType;
import model.Portrait;
import model.PortraitStore;
import model.Session;
import view.ContentText;
import view.HtmlView;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** The portrait routes: GET /portrait, GET /portrait/new, POST /portrait/upload. */
final class WebPortraitHandler {
    private final ContentController content;
    private final PortraitStore store;
    private final WebMultipartData uploads = new WebMultipartData();
    private final WebCsrf csrf = new WebCsrf();

    WebPortraitHandler(ContentController content, PortraitStore store) {
        this.content = Objects.requireNonNull(content, "content cannot be null");
        this.store = Objects.requireNonNull(store, "store cannot be null");
    }

    void handle(HttpExchange exchange, String path, Session session, String sessionToken,
                HtmlView view) throws IOException, ProgramControlException {
        switch (path) {
            case "/portrait" -> {
                if (allowed(exchange, "GET", view)) {
                    serve(exchange, session, view);
                }
            }
            case "/portrait/new" -> {
                if (allowed(exchange, "GET", view) && administrator(exchange, session, view)) {
                    form(exchange, session, sessionToken, view);
                }
            }
            case "/portrait/upload" -> {
                if (allowed(exchange, "POST", view) && administrator(exchange, session, view)) {
                    upload(exchange, session, sessionToken, view);
                }
            }
            default -> HttpWebServer.send(exchange, 404, view.error("Unknown page."));
        }
    }

    private static boolean allowed(HttpExchange exchange, String method, HtmlView view) throws IOException {
        if (method.equals(exchange.getRequestMethod())) {
            return true;
        }
        exchange.getResponseHeaders().set("Allow", method);
        HttpWebServer.send(exchange, 405, view.error("Use the displayed links and forms."));
        return false;
    }

    private static boolean administrator(HttpExchange exchange, Session session, HtmlView view)
            throws IOException {
        if (session.isAdmin()) {
            return true;
        }
        HttpWebServer.send(exchange, 403, view.error("Administrator access required."));
        return false;
    }

    /** The image itself. Any signed-in reader may load it. */
    private void serve(HttpExchange exchange, Session session, HtmlView view)
            throws IOException, ProgramControlException {
        int id = positiveId(query(exchange).get("id"));
        Optional<Portrait> portrait = store.load(content.portraitFor(id, session));
        if (portrait.isEmpty()) {
            HttpWebServer.send(exchange, 404, view.error("That agent has no portrait."));
            return;
        }
        byte[] bytes = portrait.get().bytes();
        exchange.getResponseHeaders().set("Content-Type", portrait.get().contentType());
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private void form(HttpExchange exchange, Session session, String sessionToken, HtmlView view)
            throws IOException, ProgramControlException {
        int id = positiveId(query(exchange).get("agent_id"));
        ContentEntry agent = content.read(ContentType.AGENT, id, session);
        HttpWebServer.send(exchange, 200, view.portraitForm(id, ContentText.title(ContentType.AGENT, agent),
                csrf.tokenFor(sessionToken), null));
    }

    private void upload(HttpExchange exchange, Session session, String sessionToken, HtmlView view)
            throws IOException, ProgramControlException {
        WebMultipartData.Upload form = uploads.read(exchange, "portrait");
        if (form == null) {
            HttpWebServer.send(exchange, 413, view.error("The image is too large."));
            return;
        }
        if (!form.fields().keySet().equals(Set.of("csrf", "agent_id"))
                || !csrf.valid(form.fields().get("csrf"), sessionToken)) {
            throw new IllegalArgumentException("Check the form");
        }
        int id = positiveId(form.fields().get("agent_id"));
        // The agent must exist before anything is written; this also yields the file to replace.
        String previous = content.portraitFor(id, session);
        ContentEntry agent = content.read(ContentType.AGENT, id, session);
        String stored;
        try {
            stored = store.save(form.file() == null ? new byte[0] : form.file());
        } catch (ProgramControlException exception) {
            if (exception.getCause() != null) {
                throw exception;
            }
            // A refused image is the person's to fix, so the form comes back with the reason.
            HttpWebServer.send(exchange, 400, view.portraitForm(id,
                    ContentText.title(ContentType.AGENT, agent), csrf.tokenFor(sessionToken),
                    exception.getMessage()));
            return;
        }
        try {
            content.setPortrait(id, stored, session);
        } catch (ProgramControlException | RuntimeException exception) {
            store.delete(stored);
            throw exception;
        }
        store.delete(previous);
        HttpWebServer.redirect(exchange, "/record?type=agents&id=" + id);
    }

    private static Map<String, String> query(HttpExchange exchange) {
        String raw = exchange.getRequestURI().getRawQuery();
        return WebFormData.parameters(raw == null ? "" : raw);
    }

    private static int positiveId(String value) {
        int id = Integer.parseInt(value == null ? "" : value);
        if (id < 1) {
            throw new IllegalArgumentException("Invalid ID");
        }
        return id;
    }
}
