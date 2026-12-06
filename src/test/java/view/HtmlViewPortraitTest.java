package view;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HtmlViewPortraitTest {
    private final HtmlView view = new HtmlView();

    @Test
    void aRecordWithAnImageShowsItWithEscapedAltText() {
        String page = view.record("agents #1", List.of(new HtmlView.Field("name", "Cardinal")), List.of(),
                "/portrait?id=1", "Portrait of <b>Cardinal</b>");

        assertTrue(page.contains("<img class=\"portrait\" src=\"/portrait?id=1\""), page);
        assertTrue(page.contains("alt=\"Portrait of &lt;b&gt;Cardinal&lt;/b&gt;\""), page);
    }

    @Test
    void aRecordWithoutAnImageHasNoImageTag() {
        assertFalse(view.record("agents #1", List.of(), List.of()).contains("<img"));
        assertFalse(view.record("agents #1", List.of(), List.of(), null, null).contains("<img"));
    }

    @Test
    void theUploadFormIsAMultipartFormWithAFileInputAndNoScript() {
        String page = view.portraitForm(7, "Card<inal>", "tok123", null);

        assertTrue(page.contains("action=\"/portrait/upload\""), page);
        assertTrue(page.contains("enctype=\"multipart/form-data\""), page);
        assertTrue(page.contains("type=\"file\""), page);
        assertTrue(page.contains("name=\"csrf\" value=\"tok123\""), page);
        assertTrue(page.contains("name=\"agent_id\" value=\"7\""), page);
        assertTrue(page.contains("Card&lt;inal&gt;"), page);
        assertFalse(page.contains("<script"), page);
        assertFalse(page.contains("role=\"alert\""), page);
    }

    @Test
    void anErrorIsShownAboveTheForm() {
        assertTrue(view.portraitForm(7, "Cardinal", "t", "Only PNG and JPEG images are accepted.")
                .contains("<p role=\"alert\">Only PNG and JPEG images are accepted.</p>"));
    }
}
