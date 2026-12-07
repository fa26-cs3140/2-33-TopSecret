package controller;

import com.sun.net.httpserver.HttpExchange;
import model.PortraitStore;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a multipart/form-data upload form: text fields plus one file part.
 * The body is treated as ISO-8859-1 so that every byte maps to exactly one
 * character; file bytes come back unchanged and text fields are re-decoded as UTF-8.
 */
final class WebMultipartData {
    /** The most a request may carry: the largest image plus room for the other form fields. */
    static final int MAX_BODY = PortraitStore.MAX_BYTES + 16 * 1024;

    private static final Pattern CONTENT_TYPE = Pattern.compile(
            "^multipart/form-data\\s*;\\s*boundary=(?:\"([^\"]{1,70})\"|([^\\s;\"]{1,70}))\\s*$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PART_NAME = Pattern.compile(";\\s*name=\"([^\"]*)\"");

    /** The text fields of the form and the bytes of its file part (null when it had none). */
    record Upload(Map<String, String> fields, byte[] file) { }

    /** Read the request, or answer null when it is larger than an upload may be. */
    Upload read(HttpExchange exchange, String fileField) throws IOException {
        String boundary = boundary(exchange.getRequestHeaders().getFirst("Content-Type"));
        String length = exchange.getRequestHeaders().getFirst("Content-Length");
        if (length != null && length.matches("\\d{1,18}") && Long.parseLong(length) > MAX_BODY) {
            return null;
        }
        byte[] body;
        try (InputStream input = exchange.getRequestBody()) {
            body = input.readNBytes(MAX_BODY + 1);
        }
        if (body.length > MAX_BODY) {
            return null;
        }
        return parse(new String(body, StandardCharsets.ISO_8859_1), boundary, fileField);
    }

    static Upload parse(String body, String boundary, String fileField) {
        String delimiter = "--" + boundary;
        String separator = "\r\n" + delimiter;
        if (!body.startsWith(delimiter)) {
            throw new IllegalArgumentException("Malformed upload");
        }
        Map<String, String> fields = new LinkedHashMap<>();
        byte[] file = null;
        int position = delimiter.length();
        while (true) {
            if (body.startsWith("--", position)) {
                return new Upload(fields, file);
            }
            if (!body.startsWith("\r\n", position)) {
                throw new IllegalArgumentException("Malformed upload");
            }
            int headersStart = position + 2;
            int headersEnd = body.indexOf("\r\n\r\n", headersStart);
            if (headersEnd < 0) {
                throw new IllegalArgumentException("Malformed upload");
            }
            String name = partName(body.substring(headersStart, headersEnd));
            int contentStart = headersEnd + 4;
            int contentEnd = body.indexOf(separator, contentStart);
            if (contentEnd < 0) {
                throw new IllegalArgumentException("Malformed upload");
            }
            String content = body.substring(contentStart, contentEnd);
            if (name.equals(fileField)) {
                if (file != null) {
                    throw new IllegalArgumentException("Repeated file part");
                }
                file = content.getBytes(StandardCharsets.ISO_8859_1);
            } else if (fields.put(name, new String(content.getBytes(StandardCharsets.ISO_8859_1),
                    StandardCharsets.UTF_8)) != null) {
                throw new IllegalArgumentException("Repeated field");
            }
            position = contentEnd + separator.length();
        }
    }

    static String boundary(String contentType) {
        Matcher matcher = CONTENT_TYPE.matcher(contentType == null ? "" : contentType);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Not an upload form");
        }
        return matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
    }

    private static String partName(String headers) {
        for (String line : headers.split("\r\n")) {
            if (line.regionMatches(true, 0, "Content-Disposition:", 0, 20)) {
                Matcher matcher = PART_NAME.matcher(line);
                if (matcher.find()) {
                    return matcher.group(1);
                }
            }
        }
        throw new IllegalArgumentException("Part without a name");
    }
}
