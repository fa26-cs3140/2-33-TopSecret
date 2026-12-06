package controller;

/** Per-session CSRF tokens for forms that WebEditingHandler does not own. */
final class WebCsrf {
    String tokenFor(String sessionToken) {
        throw new UnsupportedOperationException("Week two: csrf");
    }

    boolean valid(String submitted, String sessionToken) {
        throw new UnsupportedOperationException("Week two: csrf");
    }
}
