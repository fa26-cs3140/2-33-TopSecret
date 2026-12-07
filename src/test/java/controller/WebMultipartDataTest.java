package controller;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class WebMultipartDataTest {
    private static String latin1(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private static String form(String fileContent) {
        return "--XYZ\r\nContent-Disposition: form-data; name=\"csrf\"\r\n\r\nabc\r\n"
                + "--XYZ\r\nContent-Disposition: form-data; name=\"portrait\"; filename=\"a.png\"\r\n"
                + "Content-Type: image/png\r\n\r\n" + fileContent + "\r\n--XYZ--\r\n";
    }

    @Test
    void textFieldsAndTheFilePartAreSeparated() {
        WebMultipartData.Upload upload = WebMultipartData.parse(form("data"), "XYZ", "portrait");

        assertEquals(java.util.Map.of("csrf", "abc"), upload.fields());
        assertArrayEquals("data".getBytes(StandardCharsets.ISO_8859_1), upload.file());
    }

    @Test
    void everyByteOfTheFileSurvivesIncludingNulAndLineBreaks() {
        byte[] bytes = {0, (byte) 0xFF, 13, 10, 65, (byte) 0x89, 'P'};

        assertArrayEquals(bytes, WebMultipartData.parse(form(latin1(bytes)), "XYZ", "portrait").file());
    }

    @Test
    void textFieldsAreDecodedAsUtf8() {
        String body = "--XYZ\r\nContent-Disposition: form-data; name=\"note\"\r\n\r\n"
                + latin1("café".getBytes(StandardCharsets.UTF_8)) + "\r\n--XYZ--\r\n";

        assertEquals("café", WebMultipartData.parse(body, "XYZ", "portrait").fields().get("note"));
        assertNull(WebMultipartData.parse(body, "XYZ", "portrait").file());
    }

    @Test
    void aRepeatedFieldOrFilePartIsRefused() {
        String twice = "--XYZ\r\nContent-Disposition: form-data; name=\"a\"\r\n\r\n1\r\n"
                + "--XYZ\r\nContent-Disposition: form-data; name=\"a\"\r\n\r\n2\r\n--XYZ--\r\n";
        String twoFiles = "--XYZ\r\nContent-Disposition: form-data; name=\"portrait\"\r\n\r\n1\r\n"
                + "--XYZ\r\nContent-Disposition: form-data; name=\"portrait\"\r\n\r\n2\r\n--XYZ--\r\n";

        assertThrows(IllegalArgumentException.class, () -> WebMultipartData.parse(twice, "XYZ", "portrait"));
        assertThrows(IllegalArgumentException.class, () -> WebMultipartData.parse(twoFiles, "XYZ", "portrait"));
    }

    @Test
    void aMalformedBodyIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> WebMultipartData.parse("no boundary here", "XYZ", "portrait"));
        assertThrows(IllegalArgumentException.class,
                () -> WebMultipartData.parse("--XYZ\r\nContent-Disposition: form-data; name=\"a\"\r\n\r\n1",
                        "XYZ", "portrait"));
        assertThrows(IllegalArgumentException.class,
                () -> WebMultipartData.parse("--XYZ\r\nX-Other: 1\r\n\r\n1\r\n--XYZ--\r\n", "XYZ", "portrait"));
        assertThrows(IllegalArgumentException.class,
                () -> WebMultipartData.parse("--XYZ junk", "XYZ", "portrait"));
        assertThrows(IllegalArgumentException.class,
                () -> WebMultipartData.parse("--XYZ\r\nno blank line", "XYZ", "portrait"));
    }

    @Test
    void theBoundaryComesFromTheContentTypeWithOrWithoutQuotes() {
        assertEquals("XYZ", WebMultipartData.boundary("multipart/form-data; boundary=XYZ"));
        assertEquals("a b", WebMultipartData.boundary("multipart/form-data; boundary=\"a b\""));
        assertEquals("XYZ", WebMultipartData.boundary("Multipart/Form-Data;boundary=XYZ"));
    }

    @Test
    void anythingElseIsNotAnUploadForm() {
        assertThrows(IllegalArgumentException.class, () -> WebMultipartData.boundary(null));
        assertThrows(IllegalArgumentException.class,
                () -> WebMultipartData.boundary("application/x-www-form-urlencoded"));
        assertThrows(IllegalArgumentException.class, () -> WebMultipartData.boundary("multipart/form-data"));
        assertThrows(IllegalArgumentException.class,
                () -> WebMultipartData.boundary("multipart/form-data; boundary=" + "x".repeat(71)));
    }
}
