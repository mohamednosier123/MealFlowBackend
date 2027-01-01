package com.app.shared;

import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Who is doing the thing right now, when somebody is. A notification says what happened to the person who needs to know
 * next, and never to the person who just did it, so whoever publishes one has to be able to name the actor: inside a
 * request that is the signed-in user, and in a scheduled job there is nobody, which is also the truth.
 */
public final class ActingUser {

    private ActingUser() {}

    public static UUID id() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) return null;
        try {
            return UUID.fromString(String.valueOf(auth.getName()));
        } catch (RuntimeException notAUser) {
            return null;     // a system principal or an anonymous token is not a person
        }
    }
}
