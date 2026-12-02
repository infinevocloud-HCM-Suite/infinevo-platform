package com.infinevo.payroll.settlement;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * The signed-in user for audit columns, cut to their length (W-90): the account id the sign-in carries
 * (the Keycloak subject), as every other audit column stores it. A screen never prints it; the response
 * names the person beside it ({@code ActorNameService}, D-79).
 */
final class SettlementActor {

    private static final int MAX_LEN = 100;

    private SettlementActor() {}

    static String current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getName() == null || auth.getName().isBlank()) {
            return "system";
        }
        String name = auth.getName();
        return name.length() <= MAX_LEN ? name : name.substring(0, MAX_LEN);
    }
}
