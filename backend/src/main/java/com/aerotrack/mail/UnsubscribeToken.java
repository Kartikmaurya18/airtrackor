package com.aerotrack.mail;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * Signed token in every alert e-mail's unsubscribe link: HMAC-SHA256 of the account id with the server's secret.
 * Valid links turn e-mail alerts off without signing in; nobody can make one for another account.
 */
public final class UnsubscribeToken {

    private UnsubscribeToken() {
    }

    public static String sign(String secret, long accountId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] sig = mac.doFinal(("unsubscribe:" + accountId).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(sig);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static boolean valid(String secret, long accountId, String token) {
        if (secret == null || secret.isBlank() || token == null) {
            return false;
        }
        return MessageDigest.isEqual(sign(secret, accountId).getBytes(StandardCharsets.UTF_8),
                token.getBytes(StandardCharsets.UTF_8));
    }
}
