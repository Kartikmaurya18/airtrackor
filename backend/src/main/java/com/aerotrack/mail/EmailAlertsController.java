package com.aerotrack.mail;

import com.aerotrack.account.Account;
import com.aerotrack.account.AccountRepository;
import com.aerotrack.account.CurrentAccount;
import com.aerotrack.api.FeatureDisabledException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Turning e-mail alerts on or off, and the unsubscribe link in every alert e-mail. Turning them on needs a signed-in
 * account with a verified e-mail address and a server with mail set up.
 */
@RestController
public class EmailAlertsController {

    private final ObjectProvider<AccountRepository> accounts;
    private final ObjectProvider<AlertMailer> mailer;

    public EmailAlertsController(ObjectProvider<AccountRepository> accounts, ObjectProvider<AlertMailer> mailer) {
        this.accounts = accounts;
        this.mailer = mailer;
    }

    public record Setting(Boolean enabled) {
    }

    @PutMapping("/api/v1/me/email-alerts")
    public Setting set(@RequestBody(required = false) Setting body, HttpServletRequest request) {
        Long id = CurrentAccount.id(request);
        if (id == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in to change e-mail alerts");
        }
        if (body == null || body.enabled() == null) {
            throw new IllegalArgumentException("enabled is required");
        }
        AccountRepository repo = accounts.getIfAvailable();
        AlertMailer m = mailer.getIfAvailable();
        if (repo == null || m == null || !m.available()) {
            throw new FeatureDisabledException("E-mail alerts are not set up on this server.");
        }
        Account account = repo.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        if (body.enabled() && account.email() == null) {
            throw new IllegalArgumentException("Your account has no verified e-mail address to send alerts to.");
        }
        repo.setEmailAlerts(id, body.enabled());
        return new Setting(body.enabled());
    }

    /** The link in every alert e-mail. Idempotent; works without signing in because the token is signed. */
    @GetMapping(value = "/api/v1/unsubscribe", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> unsubscribe(@RequestParam long u, @RequestParam String t) {
        if (!turnOff(u, t)) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(page("This link is not valid",
                    "The unsubscribe link is incomplete or has been changed. You can turn e-mail alerts off in the "
                            + "Alerts panel after signing in."));
        }
        return ResponseEntity.ok(page("You are unsubscribed",
                "AeroTrack will no longer e-mail you alerts. You can turn them back on in the Alerts panel."));
    }

    /** One-click unsubscribe from the mail app (RFC 8058): a POST to the same link. */
    @PostMapping("/api/v1/unsubscribe")
    public ResponseEntity<Void> oneClick(@RequestParam long u, @RequestParam String t) {
        return turnOff(u, t) ? ResponseEntity.ok().build() : ResponseEntity.badRequest().build();
    }

    private boolean turnOff(long accountId, String token) {
        AlertMailer m = mailer.getIfAvailable();
        AccountRepository repo = accounts.getIfAvailable();
        if (m == null || repo == null || !UnsubscribeToken.valid(m.unsubscribeSecret(), accountId, token)) {
            return false;
        }
        repo.setEmailAlerts(accountId, false);
        return true;
    }

    private static String page(String title, String text) {
        return "<!doctype html><html lang=\"en\"><meta charset=\"utf-8\"><meta name=\"viewport\" "
                + "content=\"width=device-width,initial-scale=1\"><title>" + title + "</title>"
                + "<body style=\"font-family:system-ui,sans-serif;max-width:32rem;margin:4rem auto;padding:0 1rem;"
                + "color:#111827\"><h1 style=\"font-size:1.25rem\">" + title + "</h1><p>" + text
                + "</p><p><a href=\"/\">Back to AeroTrack India</a></p></body></html>";
    }
}
