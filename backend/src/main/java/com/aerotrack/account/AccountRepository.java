package com.aerotrack.account;

import com.aerotrack.api.LimitReachedException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;

/** Accounts in PostgreSQL ("db" profile). */
@Repository
@ConditionalOnProperty(name = "aerotrack.accounts.enabled", havingValue = "true")
public class AccountRepository {

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;
    private final AccountLimits limits;

    public AccountRepository(JdbcClient jdbc, ApplicationEventPublisher events, AccountLimits limits) {
        this.jdbc = jdbc;
        this.events = events;
        this.limits = limits;
    }

    /** Creates the account on first sign-in; afterwards refreshes e-mail, name and last sign-in time. */
    public Account signIn(String provider, String subject, String email, String displayName) {
        // Known accounts always get in; new ones only while the site is under its limit.
        boolean known = jdbc.sql("SELECT count(*) FROM app_user WHERE provider = ? AND subject = ?")
                .param(provider).param(subject).query(Long.class).single() > 0;
        if (!known && jdbc.sql("SELECT count(*) FROM app_user").query(Long.class).single() >= limits.maxUsers()) {
            throw new LimitReachedException("AeroTrack has reached its limit of accounts for now.");
        }
        return jdbc.sql("""
                        INSERT INTO app_user (provider, subject, email, display_name)
                        VALUES (:provider, :subject, :email, :name)
                        ON CONFLICT (provider, subject) DO UPDATE
                            SET email = excluded.email, display_name = excluded.display_name, last_login_at = now()
                        RETURNING id, provider, subject, email, display_name, created_at, last_login_at, email_alerts""")
                .param("provider", provider).param("subject", subject).param("email", email)
                .param("name", displayName)
                .query(AccountRepository::account).single();
    }

    public Optional<Account> find(long id) {
        return jdbc.sql("""
                        SELECT id, provider, subject, email, display_name, created_at, last_login_at, email_alerts
                        FROM app_user WHERE id = ?""")
                .param(id).query(AccountRepository::account).optional();
    }

    /** Turns e-mail alerts on or off. Returns false if the account does not exist. */
    public boolean setEmailAlerts(long id, boolean enabled) {
        return jdbc.sql("UPDATE app_user SET email_alerts = ? WHERE id = ?").param(enabled).param(id).update() > 0;
    }

    /** Deletes the account and ends all of its sessions. Returns false if it did not exist. */
    @Transactional
    public boolean delete(long id) {
        jdbc.sql("DELETE FROM spring_session WHERE principal_name = ?")
                .param(CurrentAccount.principalName(id)).update();
        boolean deleted = jdbc.sql("DELETE FROM app_user WHERE id = ?").param(id).update() > 0;
        events.publishEvent(new AccountDeleted(id));
        return deleted;
    }

    private static Account account(ResultSet rs, int n) throws SQLException {
        return new Account(rs.getLong("id"), rs.getString("provider"), rs.getString("subject"),
                rs.getString("email"), rs.getString("display_name"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("last_login_at").toInstant(),
                rs.getBoolean("email_alerts"));
    }
}
