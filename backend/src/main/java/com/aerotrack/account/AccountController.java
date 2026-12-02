package com.aerotrack.account;

import com.aerotrack.api.FeatureDisabledException;
import com.aerotrack.api.NotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import com.aerotrack.mail.AlertMailer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Who is signed in, the local test login, and account deletion. Sign-in and sign-out: SecurityConfig. */
@RestController
public class AccountController {

    private final ObjectProvider<AccountRepository> accounts;
    private final AuthProperties auth;
    private final ObjectProvider<AlertMailer> mailer;

    public AccountController(ObjectProvider<AccountRepository> accounts, AuthProperties auth,
                             ObjectProvider<AlertMailer> mailer) {
        this.accounts = accounts;
        this.auth = auth;
        this.mailer = mailer;
    }

    /**
     * Always 200, so the app can decide what to show: whether accounts exist on this server, how to sign in, and
     * the signed-in user (or null). Also issues the CSRF cookie the app needs for sign-out and deletion.
     */
    @GetMapping("/api/v1/me")
    public Me me(HttpServletRequest request) {
        if (request.getAttribute(CsrfToken.class.getName()) instanceof CsrfToken csrf) {
            csrf.getToken(); // loads the token, so the XSRF-TOKEN cookie is written
        }
        AccountRepository repo = accounts.getIfAvailable();
        if (repo == null) {
            return new Me(false, List.of(), null, false);
        }
        List<SignInOption> options = new ArrayList<>();
        if (auth.googleConfigured()) {
            options.add(new SignInOption("google", "Sign in with Google", SecurityConfig.GOOGLE_START));
        }
        if (auth.devLogin()) {
            options.add(new SignInOption("dev", "Test sign-in (development only)", "/api/v1/auth/dev-login"));
        }
        Long id = CurrentAccount.id(request);
        User user = null;
        if (id != null) {
            user = repo.find(id).map(User::of).orElse(null);
            if (user == null) {
                CurrentAccount.signOut(request); // the account was deleted from another session
            }
        }
        AlertMailer m = mailer.getIfAvailable();
        return new Me(true, options, user, m != null && m.available());
    }

    /** Local test login (aerotrack.auth.dev-login=true; servers refuse to start with it). */
    @PostMapping("/api/v1/auth/dev-login")
    public User devLogin(@RequestBody(required = false) DevLogin body, HttpServletRequest request) {
        if (!auth.devLogin()) {
            throw new NotFoundException("Not available");
        }
        String name = body == null || body.name() == null || body.name().isBlank() ? "Test user" : body.name().trim();
        if (name.length() > 64) {
            throw new IllegalArgumentException("name must be at most 64 characters");
        }
        String email = body == null || body.email() == null || body.email().isBlank() ? null : body.email().trim();
        Account account = repo().signIn("dev", name.toLowerCase(Locale.ROOT), email, name);
        CurrentAccount.signIn(request, account);
        return User.of(account);
    }

    /** Deletes the signed-in account and everything stored for it, and signs it out everywhere. */
    @DeleteMapping("/api/v1/me")
    public ResponseEntity<Void> delete(HttpServletRequest request) {
        Long id = CurrentAccount.id(request);
        if (id == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        repo().delete(id);
        CurrentAccount.signOut(request);
        return ResponseEntity.noContent().build();
    }

    private AccountRepository repo() {
        AccountRepository repo = accounts.getIfAvailable();
        if (repo == null) {
            throw new FeatureDisabledException("Accounts need a database (start the server with the db profile).");
        }
        return repo;
    }

    /** emailAlertsAvailable: the server can send alert e-mails (the user turns them on in the Alerts panel). */
    public record Me(boolean accountsAvailable, List<SignInOption> signIn, User user, boolean emailAlertsAvailable) {
    }

    public record SignInOption(String id, String label, String url) {
    }

    public record User(long id, String name, String email, String provider, Instant memberSince, boolean emailAlerts) {
        static User of(Account a) {
            return new User(a.id(), a.displayName(), a.email(), a.provider(), a.createdAt(), a.emailAlerts());
        }
    }

    public record DevLogin(String name, String email) {
    }
}
