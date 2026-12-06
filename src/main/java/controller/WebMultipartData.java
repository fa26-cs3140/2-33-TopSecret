package controller;

import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.util.Map;

/** Reads a multipart/form-data upload form: text fields plus one file part. */
final class WebMultipartData {
    /** The text fields of the form and the bytes of its file part (null when it had none). */
    record Upload(Map<String, String> fields, byte[] file) { }

    /** Read the request, or answer null when it is larger than an upload may be. */
    Upload read(HttpExchange exchange, String fileField) throws IOException {
        throw new UnsupportedOperationException("Week two: multipart read");
    }

    static Upload parse(String body, String boundary, String fileField) {
        throw new UnsupportedOperationException("Week two: multipart parse");
    }

    static String boundary(String contentType) {
        throw new UnsupportedOperationException("Week two: multipart boundary");
    }
}
