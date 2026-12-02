package com.aerotrack.mail;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * E-mail alert settings (aerotrack.mail.*). The SMTP server itself is configured with Spring's spring.mail.*
 * settings. E-mail alerts are offered only when the SMTP host, the sender, the site address and the secret are all
 * set (see {@link AlertMailer#available()}).
 *
 * @param from              sender address; must be allowed by the SMTP provider
 * @param publicUrl         the site's address, used for links in e-mails (e.g. https://example.onrender.com)
 * @param unsubscribeSecret signs the unsubscribe links, so nobody can unsubscribe someone else
 * @param dailyLimit        e-mails per account per day; alerts beyond it still show in the app
 */
@ConfigurationProperties("aerotrack.mail")
public record MailProperties(String from, String publicUrl, String unsubscribeSecret, int dailyLimit) {

    static boolean set(String s) {
        return s != null && !s.isBlank();
    }

    /** The site address without a trailing slash, or null. */
    public String site() {
        return set(publicUrl) ? publicUrl.strip().replaceAll("/+$", "") : null;
    }

    public boolean complete() {
        return set(from) && site() != null && set(unsubscribeSecret);
    }
}
