package com.aerotrack.account;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Limits that keep the free database and the site usable (aerotrack.accounts.*).
 *
 * @param enabled        accounts are switched on (the db profile does this)
 * @param maxUsers       no new accounts beyond this many (people already signed up can always sign in); the free
 *                       Neon database holds 1 GB
 * @param writesPerMinute changes per account per minute through /api/v1/me/** (prod profile)
 * @param writeBurst     changes one account may make at once
 */
@ConfigurationProperties("aerotrack.accounts")
public record AccountLimits(boolean enabled, int maxUsers, int writesPerMinute, int writeBurst) {
}
