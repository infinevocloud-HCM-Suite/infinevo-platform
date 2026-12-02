package com.infinevo.hrms.exit;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * The signed-in user for audit columns, cut to their length (W-103), as {@code SettlementActor} does in payroll: the
 * account's subject, which a screen never prints. Responses name the person beside it ({@code ActorNameService}).
 */
final class ExitActor {

    static final String SYSTEM = "system";
    private static final int MAX_LEN = 100;

    private ExitActor() {}

    static String current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getName() == null || auth.getName().isBlank()) {
            return SYSTEM;
        }
        String name = auth.getName();
        return name.length() <= MAX_LEN ? name : name.substring(0, MAX_LEN);
    }
}
