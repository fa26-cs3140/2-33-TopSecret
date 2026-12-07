package controller;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Per-session CSRF tokens for forms that WebEditingHandler does not own.
 * A token is an HMAC of the session token under a key that exists only in this
 * object's memory, so it is stable for one session and useless for any other.
 */
final class WebCsrf {
    private final byte[] key = new byte[32];

    WebCsrf() {
        new SecureRandom().nextBytes(key);
    }

    String tokenFor(String sessionToken) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    mac.doFinal(sessionToken.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("CSRF protection unavailable", exception);
        }
    }

    boolean valid(String submitted, String sessionToken) {
        return submitted != null && MessageDigest.isEqual(
                submitted.getBytes(StandardCharsets.US_ASCII),
                tokenFor(sessionToken).getBytes(StandardCharsets.US_ASCII));
    }
}
