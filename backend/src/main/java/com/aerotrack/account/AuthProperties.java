package com.aerotrack.account;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Sign-in settings. Google sign-in is offered when both Google values are set (a Google Cloud OAuth client,
 * docs/deploy-render.md). {@code devLogin} is a local test login without Google; servers refuse to start with it.
 */
@ConfigurationProperties("aerotrack.auth")
public record AuthProperties(String googleClientId, String googleClientSecret, boolean devLogin) {

    public boolean googleConfigured() {
        return googleClientId != null && !googleClientId.isBlank()
                && googleClientSecret != null && !googleClientSecret.isBlank();
    }
}
