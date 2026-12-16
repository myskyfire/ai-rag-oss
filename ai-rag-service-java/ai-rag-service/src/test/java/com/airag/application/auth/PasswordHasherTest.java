package com.airag.application.auth;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordHasherTest {

    private final PasswordHasher hasher = new PasswordHasher();

    @Test
    void shouldVerifyCorrectPassword() {
        String hash = hasher.hash("s3cretPass");
        assertTrue(hash.startsWith("pbkdf2$"));
        assertTrue(hasher.verify("s3cretPass", hash));
    }

    @Test
    void shouldRejectWrongPassword() {
        String hash = hasher.hash("s3cretPass");
        assertFalse(hasher.verify("wrongPass", hash));
    }

    @Test
    void shouldProduceDifferentHashForSamePassword() {
        String a = hasher.hash("samePassword");
        String b = hasher.hash("samePassword");
        assertNotEquals(a, b, "每次哈希应使用不同随机盐");
        assertTrue(hasher.verify("samePassword", a));
        assertTrue(hasher.verify("samePassword", b));
    }

    @Test
    void shouldRejectMalformedHash() {
        assertFalse(hasher.verify("anything", "not-a-hash"));
        assertFalse(hasher.verify("anything", "pbkdf2$abc$def$ghi"));
        assertFalse(hasher.verify("anything", null));
        assertFalse(hasher.verify(null, "pbkdf2$120000$c2FsdA==$aGFzaA=="));
    }
}
