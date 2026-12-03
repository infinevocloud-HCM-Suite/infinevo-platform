package com.infinevo.core.letter;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Who is acting, for created_by and issued_by - the token's subject, or {@code system}. */
final class LetterActor {

    private LetterActor() {}

    static String current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)) {
            String name = auth.getName();
            if (name != null && !name.isBlank()) {
                return name.length() > 100 ? name.substring(0, 100) : name;
            }
        }
        return "system";
    }
}
