package com.aerotrack.account;

import java.time.Instant;

/**
 * A signed-up user. Only what sign-in needs: the provider's account ID, e-mail and display name. The e-mail is only
 * kept when the provider says it is verified. {@code emailAlerts}: the user asked for alerts by e-mail.
 */
public record Account(long id, String provider, String subject, String email, String displayName,
                      Instant createdAt, Instant lastLoginAt, boolean emailAlerts) {
}
