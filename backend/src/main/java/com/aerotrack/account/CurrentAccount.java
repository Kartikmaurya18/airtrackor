package com.aerotrack.account;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

/** The signed-in account is kept in the session as its ID only. */
public final class CurrentAccount {

    static final String ACCOUNT_ID = "aerotrack.accountId";
    /** Spring Session's index attribute (FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME). */
    static final String PRINCIPAL_INDEX =
            "org.springframework.session.FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME";

    private CurrentAccount() {
    }

    static String principalName(long accountId) {
        return "user:" + accountId;
    }

    /** Marks the session as signed in. Changes the session ID first (session fixation protection). */
    static void signIn(HttpServletRequest request, Account account) {
        request.getSession(true);
        request.changeSessionId();
        HttpSession session = request.getSession();
        session.setAttribute(ACCOUNT_ID, account.id());
        session.setAttribute(PRINCIPAL_INDEX, principalName(account.id()));
    }

    /** The signed-in account's ID, or null. */
    public static Long id(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session == null ? null : (Long) session.getAttribute(ACCOUNT_ID);
    }

    static void signOut(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
    }
}
