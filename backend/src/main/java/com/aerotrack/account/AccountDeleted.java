package com.aerotrack.account;

/** Published after an account and its data are deleted, so in-memory parts (alert checks) can forget it. */
public record AccountDeleted(long accountId) {
}
