package com.aerotrack.mail;

import com.aerotrack.account.Account;
import com.aerotrack.account.AccountRepository;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Sends a fired alert by e-mail to accounts that turned e-mail alerts on. Sending happens on its own thread so a slow
 * mail server never delays the alert checks. At most {@link MailProperties#dailyLimit()} e-mails per account per
 * day (alerts still show in the app), and only to the account's verified address.
 */
@Component
@ConditionalOnProperty(name = "aerotrack.accounts.enabled", havingValue = "true")
public class AlertMailer {

    private static final Logger log = LoggerFactory.getLogger(AlertMailer.class);
    private static final DateTimeFormatter IST = DateTimeFormatter.ofPattern("d MMM, HH:mm 'IST'", Locale.ENGLISH)
            .withZone(ZoneId.of("Asia/Kolkata"));

    private final ObjectProvider<JavaMailSender> sender;
    private final AccountRepository accounts;
    private final MailProperties props;
    private final Clock clock;
    private final MeterRegistry registry;
    private final Map<Long, Sent> sentToday = new ConcurrentHashMap<>();
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(200), r -> {
                Thread t = new Thread(r, "alert-mail");
                t.setDaemon(true);
                return t;
            }, (r, e) -> log.warn("E-mail queue full; an alert e-mail was dropped (the alert still shows in the app)"));

    private record Sent(LocalDate day, int count) {
    }

    public AlertMailer(ObjectProvider<JavaMailSender> sender, AccountRepository accounts, MailProperties props,
                       Clock clock, MeterRegistry registry) {
        this.registry = registry;
        this.sender = sender;
        this.accounts = accounts;
        this.props = props;
        this.clock = clock;
    }

    /** E-mail alerts can be offered: an SMTP server, a sender, a site address and a secret are all configured. */
    public boolean available() {
        return sender.getIfAvailable() != null && props.complete();
    }

    public String unsubscribeSecret() {
        return props.unsubscribeSecret();
    }

    /** Queues the e-mail for the account if it wants one. Returns immediately. */
    public void alertFired(long accountId, String message, Instant at) {
        if (!available()) {
            return;
        }
        executor.execute(() -> {
            try {
                Account account = accounts.find(accountId).orElse(null);
                if (account == null || !account.emailAlerts() || account.email() == null || !underLimit(accountId)) {
                    return;
                }
                JavaMailSender mail = sender.getObject();
                mail.send(compose(mail.createMimeMessage(), account, message, at));
                registry.counter("aerotrack.mail.sent", "result", "ok").increment();
            } catch (Exception e) {
                registry.counter("aerotrack.mail.sent", "result", "failed").increment();
                log.warn("Alert e-mail not sent: {}", e.toString());
            }
        });
    }

    private boolean underLimit(long accountId) {
        LocalDate today = LocalDate.now(clock.withZone(ZoneId.of("UTC")));
        Sent now = sentToday.merge(accountId, new Sent(today, 1),
                (old, fresh) -> old.day().equals(today) ? new Sent(today, old.count() + 1) : fresh);
        return now.count() <= props.dailyLimit();
    }

    /** The e-mail for one alert. Plain text; the unsubscribe link is also in the List-Unsubscribe headers. */
    MimeMessage compose(MimeMessage mime, Account account, String message, Instant at) throws Exception {
        String unsubscribe = unsubscribeLink(account.id());
        MimeMessageHelper h = new MimeMessageHelper(mime, false, "UTF-8");
        h.setFrom(props.from(), "AeroTrack India");
        h.setTo(account.email());
        h.setSubject("AeroTrack alert: " + oneLine(message));
        h.setText("""
                AeroTrack India alert

                %s
                %s

                Open the map: %s

                You get this e-mail because you turned on e-mail alerts in AeroTrack.
                To stop them, open this link (no sign-in needed):
                %s
                """.formatted(oneLine(message), IST.format(at), props.site(), unsubscribe), false);
        mime.setHeader("List-Unsubscribe", "<" + unsubscribe + ">");
        mime.setHeader("List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
        mime.saveChanges();
        return mime;
    }

    String unsubscribeLink(long accountId) {
        return props.site() + "/api/v1/unsubscribe?u=" + accountId + "&t="
                + UnsubscribeToken.sign(props.unsubscribeSecret(), accountId);
    }

    /** Alert text contains user-chosen labels: no line breaks in a subject line. */
    private static String oneLine(String s) {
        return s.replaceAll("[\\r\\n\\p{Cntrl}]+", " ").strip();
    }

    @PreDestroy
    void stop() {
        executor.shutdown();
    }
}
