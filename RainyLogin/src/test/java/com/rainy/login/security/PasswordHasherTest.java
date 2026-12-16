package com.rainy.login.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordHasherTest {

    @Test
    void hashAndVerifyRoundTripWithRandomSalt() {
        PasswordHasher hasher = new PasswordHasher(1_000);
        String first = hasher.hash("Rainy2026");
        String second = hasher.hash("Rainy2026");

        assertTrue(first.startsWith("pbkdf2_sha256$1000$"));
        assertNotEquals(first, second, "每个密码必须使用独立随机盐");
        assertNotEquals(first, "Rainy2026");
        assertTrue(hasher.verify("Rainy2026", first));
        assertTrue(hasher.verify("Rainy2026", second));
        assertFalse(hasher.verify("Rainy2025", first));
        assertFalse(hasher.verify("", first));
    }

    @Test
    void malformedOrNullHashesFailSafely() {
        PasswordHasher hasher = new PasswordHasher(1_000);
        assertFalse(hasher.verify("x", null));
        assertFalse(hasher.verify(null, "pbkdf2_sha256$1000$abc$def"));
        assertFalse(hasher.verify("x", "plain-text-password"));
        assertFalse(hasher.verify("x", "pbkdf2_sha256$0$abc$def"));
        assertFalse(hasher.verify("x", "pbkdf2_sha256$100000000$abc$def"));
        assertFalse(hasher.isEncoded("pbkdf2_sha256$1000$notbase64!$x"));
    }

    @Test
    void needsRehashWhenConfiguredIterationsIncrease() {
        PasswordHasher hasher = new PasswordHasher(1_000);
        String old = hasher.hash("Rainy2026");
        assertFalse(hasher.needsRehash(old));

        hasher.setIterations(2_000);
        assertTrue(hasher.needsRehash(old));
        assertTrue(hasher.verify("Rainy2026", old), "旧哈希仍按自身记录的迭代次数验证");
        String upgraded = hasher.hash("Rainy2026");
        assertTrue(upgraded.startsWith("pbkdf2_sha256$2000$"));
        assertFalse(hasher.needsRehash(upgraded));
    }

    @Test
    void rejectsInvalidIterationConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> new PasswordHasher(0));
    }
}
