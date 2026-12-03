package com.aerotrack.api;

import com.aerotrack.account.AccountLimits;
import com.aerotrack.account.CurrentAccount;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.util.Set;

/**
 * Per-account limit on changes made through /api/v1/me/** (saving filters, watchlist and alert changes, e-mail
 * settings, deleting the account). The per-address limit alone lets one signed-in person fill the free database
 * from many addresses, or keep one address busy for everyone behind it. Reads are not limited here.
 */
@Component
@ConditionalOnProperty(name = {"aerotrack.rate-limit.enabled", "aerotrack.accounts.enabled"}, havingValue = "true")
public class AccountWriteLimitFilter extends OncePerRequestFilter {

    private static final Set<String> READS = Set.of("GET", "HEAD", "OPTIONS");

    private final TokenBucketLimiter limiter;
    private final Counter rejected;

    public AccountWriteLimitFilter(AccountLimits limits, Clock clock, MeterRegistry registry) {
        this.limiter = new TokenBucketLimiter(limits.writesPerMinute(), limits.writeBurst(), clock);
        this.rejected = Counter.builder("aerotrack.api.rate.limited").tag("by", "account").register(registry);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/v1/me/") && !request.getRequestURI().equals("/api/v1/me")
                || READS.contains(request.getMethod());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Long account = CurrentAccount.id(request);
        long waitMs = account == null ? 0 : limiter.take("account:" + account);
        if (waitMs == 0) {
            chain.doFilter(request, response);
            return;
        }
        rejected.increment();
        TokenBucketLimiter.reject(response, waitMs, "this account");
    }
}
