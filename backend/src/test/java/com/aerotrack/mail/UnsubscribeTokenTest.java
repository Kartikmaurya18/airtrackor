package com.aerotrack.mail;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class UnsubscribeTokenTest {

    static final String SECRET = "0123456789abcdef0123456789abcdef-test";

    @Test
    void aTokenOnlyWorksForItsOwnAccountAndSecret() {
        String token = UnsubscribeToken.sign(SECRET, 42);
        assertThat(UnsubscribeToken.valid(SECRET, 42, token)).isTrue();
        assertThat(UnsubscribeToken.valid(SECRET, 43, token)).isFalse();
        assertThat(UnsubscribeToken.valid("another-secret-another-secret-0000", 42, token)).isFalse();
    }

    @Test
    void tamperedOrMissingTokensAreRefused() {
        String token = UnsubscribeToken.sign(SECRET, 42);
        assertThat(UnsubscribeToken.valid(SECRET, 42, token.substring(1))).isFalse();
        assertThat(UnsubscribeToken.valid(SECRET, 42, token + "x")).isFalse();
        assertThat(UnsubscribeToken.valid(SECRET, 42, "")).isFalse();
        assertThat(UnsubscribeToken.valid(SECRET, 42, null)).isFalse();
        assertThat(UnsubscribeToken.valid("", 42, token)).isFalse();
        assertThat(UnsubscribeToken.valid(null, 42, token)).isFalse();
    }

    @Test
    void tokensAreUrlSafe() {
        assertThat(UnsubscribeToken.sign(SECRET, 7)).matches("[A-Za-z0-9_-]{43}");
    }
}
