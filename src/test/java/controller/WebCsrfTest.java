package controller;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WebCsrfTest {
    @Test
    void aTokenIsStablePerSessionAndDiffersBetweenSessions() {
        WebCsrf csrf = new WebCsrf();

        assertEquals(csrf.tokenFor("one"), csrf.tokenFor("one"));
        assertNotEquals(csrf.tokenFor("one"), csrf.tokenFor("two"));
        assertNotEquals(csrf.tokenFor("one"), new WebCsrf().tokenFor("one"));
    }

    @Test
    void onlyTheTokenOfThatSessionIsValid() {
        WebCsrf csrf = new WebCsrf();

        assertTrue(csrf.valid(csrf.tokenFor("one"), "one"));
        assertFalse(csrf.valid(csrf.tokenFor("two"), "one"));
        assertFalse(csrf.valid("", "one"));
        assertFalse(csrf.valid(null, "one"));
    }
}
