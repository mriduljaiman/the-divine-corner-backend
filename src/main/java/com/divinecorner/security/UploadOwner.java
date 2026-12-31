package com.divinecorner.security;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Who owns an upload: the logged-in customer, or a visitor known only by a random key kept in their browser.
 * The key is hashed into a version 3 UUID, while accounts have version 4 ids, so a visitor can never
 * reach a customer's files by sending that customer's id.
 */
public final class UploadOwner {

    public static final String GUEST_HEADER = "X-Guest-Key";
    private static final Pattern KEY = Pattern.compile("[0-9a-f]{64}");

    private UploadOwner() {
    }

    public static UUID of(UUID userId, String guestKey) {
        if (userId != null) return userId;
        if (guestKey != null && KEY.matcher(guestKey).matches()) {
            return UUID.nameUUIDFromBytes(("guest:" + guestKey).getBytes(StandardCharsets.US_ASCII));
        }
        // also what an expired login gets, so the website renews it and repeats the request
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please reload the page and try again");
    }

    public static boolean isGuest(UUID ownerId) {
        return ownerId.version() == 3;
    }
}
