package com.divinecorner.security;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class UploadOwnerTest {

    private static final String KEY = "ab".repeat(32);

    @Test
    void loginWinsOverGuestKey() {
        UUID user = UUID.randomUUID();
        assertEquals(user, UploadOwner.of(user, KEY));
        assertFalse(UploadOwner.isGuest(user));
    }

    @Test
    void sameKeySameOwnerAndNeverAnAccountId() {
        UUID guest = UploadOwner.of(null, KEY);
        assertEquals(guest, UploadOwner.of(null, KEY));
        assertNotEquals(guest, UploadOwner.of(null, "cd".repeat(32)));
        assertTrue(UploadOwner.isGuest(guest));
    }

    @Test
    void weakOrMissingKeyIsRefused() {
        for (String bad : new String[]{null, "", "1", UUID.randomUUID().toString(), KEY + "0"}) {
            assertThrows(ResponseStatusException.class, () -> UploadOwner.of(null, bad));
        }
    }
}
