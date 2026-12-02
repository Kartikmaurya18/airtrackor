package com.aerotrack.config;

import com.aerotrack.account.AuthProperties;
import com.aerotrack.mail.MailProperties;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Refuses to start a server ("prod" profile) on anything but simulated traffic, unless private live mode is on
 * and the whole site is behind the password ({@link PrivateLiveMode}). The free adsb.fi data is for personal,
 * non-commercial use only; showing it publicly needs a licence, an explicit code change and review.
 * Live data is never stored, in any mode.
 */
@Component
@Profile("prod")
public class ProductionGuard implements InitializingBean {

    private final AeroTrackProperties props;
    private final Environment env;
    private final AuthProperties auth;
    private final MailProperties mail;

    public ProductionGuard(AeroTrackProperties props, Environment env, AuthProperties auth, MailProperties mail) {
        this.props = props;
        this.env = env;
        this.auth = auth;
        this.mail = mail;
    }

    @Override
    public void afterPropertiesSet() {
        check(props, PrivateLiveMode.allowed(env));
        checkAuth(auth);
        checkMail(env.getProperty("spring.mail.host"), mail);
    }

    /**
     * When an SMTP server is configured, e-mails must carry working, safe links: the sender, an https site address
     * and a long random secret for the unsubscribe links are required.
     */
    static void checkMail(String smtpHost, MailProperties mail) {
        if (smtpHost == null || smtpHost.isBlank()) {
            return;
        }
        if (!mail.complete()) {
            throw new IllegalStateException("spring.mail.host is set, so aerotrack.mail.from, aerotrack.mail.public-url "
                    + "and aerotrack.mail.unsubscribe-secret must be set too (AEROTRACK_MAIL_FROM, AEROTRACK_PUBLIC_URL, "
                    + "AEROTRACK_MAIL_SECRET).");
        }
        if (!mail.site().startsWith("https://")) {
            throw new IllegalStateException("aerotrack.mail.public-url must start with https:// on a server.");
        }
        if (mail.unsubscribeSecret().strip().length() < 32) {
            throw new IllegalStateException("aerotrack.mail.unsubscribe-secret must be at least 32 characters.");
        }
    }

    /** The local test login lets anyone sign in as anyone: never on a server. */
    static void checkAuth(AuthProperties auth) {
        if (auth.devLogin()) {
            throw new IllegalStateException("The prod profile does not allow aerotrack.auth.dev-login=true.");
        }
    }

    static void check(AeroTrackProperties props, boolean privateLive) {
        if (props.source() != AeroTrackProperties.SourceType.SYNTHETIC && !privateLive) {
            throw new IllegalStateException("The prod profile only allows aerotrack.source=synthetic: "
                    + props.source() + " data is not licensed for public display.");
        }
        if (!props.history().storeSources().stream().allMatch("synthetic"::equals)) {
            throw new IllegalStateException("The prod profile only allows storing synthetic history.");
        }
    }
}
