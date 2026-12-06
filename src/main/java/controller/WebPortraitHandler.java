package controller;

import com.sun.net.httpserver.HttpExchange;
import model.PortraitStore;
import model.Session;
import view.HtmlView;

import java.io.IOException;

/** The portrait routes: GET /portrait, GET /portrait/new, POST /portrait/upload. */
final class WebPortraitHandler {
    WebPortraitHandler(ContentController content, PortraitStore store) { }

    void handle(HttpExchange exchange, String path, Session session, String sessionToken,
                HtmlView view) throws IOException, ProgramControlException {
        throw new UnsupportedOperationException("Week two: portrait routes");
    }
}
