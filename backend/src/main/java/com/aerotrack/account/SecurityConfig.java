package com.aerotrack.account;

import com.aerotrack.api.LimitReachedException;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

/**
 * Web security. Everything stays public (the map needs no account); accounts only add personal features.
 * <ul>
 *   <li>Google sign-in (OpenID Connect) under /api/v1/auth/, so the web server's /api proxy route covers it.</li>
 *   <li>CSRF protection for every state-changing request: the browser app reads the XSRF-TOKEN cookie and sends
 *       it back in the X-XSRF-TOKEN header.</li>
 *   <li>No form or Basic login: the Basic credentials of a password-protected site belong to the web server and
 *       are ignored here.</li>
 * </ul>
 */
@Configuration
public class SecurityConfig {

    public static final String GOOGLE_START = "/api/v1/auth/oauth2/authorization/google";
    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    @Bean
    SecurityFilterChain webSecurity(HttpSecurity http, AuthProperties auth,
                                    ObjectProvider<AccountRepository> accounts) throws Exception {
        http.authorizeHttpRequests(a -> a.anyRequest().permitAll())
                .csrf(c -> c.spa().ignoringRequestMatchers("/api/v1/unsubscribe"))
                .requestCache(r -> r.disable())
                .formLogin(f -> f.disable())
                .httpBasic(b -> b.disable())
                .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .logout(l -> l.logoutUrl("/api/v1/auth/logout")
                        .logoutSuccessHandler((req, res, a) -> res.setStatus(HttpServletResponse.SC_NO_CONTENT)));

        AccountRepository repo = accounts.getIfAvailable();
        if (repo != null && auth.googleConfigured()) {
            ClientRegistration google = CommonOAuth2Provider.GOOGLE.getBuilder("google")
                    .clientId(auth.googleClientId())
                    .clientSecret(auth.googleClientSecret())
                    .redirectUri("{baseUrl}/api/v1/auth/oauth2/code/{registrationId}")
                    .build();
            http.oauth2Login(o -> o
                    .clientRegistrationRepository(new InMemoryClientRegistrationRepository(google))
                    .authorizationEndpoint(e -> e.baseUri("/api/v1/auth/oauth2/authorization"))
                    .redirectionEndpoint(e -> e.baseUri("/api/v1/auth/oauth2/code/*"))
                    .successHandler((request, response, authentication) -> {
                        OidcUser user = (OidcUser) ((OAuth2AuthenticationToken) authentication).getPrincipal();
                        String email = Boolean.TRUE.equals(user.getEmailVerified()) ? user.getEmail() : null;
                        try {
                            Account account = repo.signIn("google", user.getSubject(), email, user.getFullName());
                            CurrentAccount.signIn(request, account);
                            response.sendRedirect("/?signedIn=1");
                        } catch (LimitReachedException full) {
                            response.sendRedirect("/?signInFull=1");
                        }
                    })
                    .failureHandler((request, response, e) -> {
                        log.warn("Google sign-in failed: {}", e.getMessage());
                        response.sendRedirect("/?signInFailed=1");
                    }));
            log.info("Google sign-in enabled");
        }
        return http.build();
    }
}
