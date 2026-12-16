package com.rainy.login.security;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordPolicyTest {

    @Test
    void defaultPolicyAcceptsReasonablePassword() {
        PasswordPolicy policy = PasswordPolicy.defaults();
        assertTrue(policy.validate("Rainy2026").valid());
        assertTrue(policy.validate("Str0ngPass!").valid());
    }

    @Test
    void defaultPolicyReportsSpecificFailures() {
        PasswordPolicy policy = PasswordPolicy.defaults();
        assertEquals(PasswordPolicy.Reason.TOO_SHORT, policy.validate("Ab1").reason());
        assertEquals(PasswordPolicy.Reason.TOO_LONG,
                policy.validate("Aa1" + "x".repeat(80)).reason());
        assertEquals(PasswordPolicy.Reason.MISSING_DIGIT, policy.validate("abcdefgh").reason());
        assertEquals(PasswordPolicy.Reason.MISSING_LETTER, policy.validate("23456789").reason());
        assertEquals(PasswordPolicy.Reason.BANNED, policy.validate("12345678").reason());
        assertEquals(PasswordPolicy.Reason.BANNED, policy.validate("Password123").reason());
        assertEquals(PasswordPolicy.Reason.SEQUENTIAL, policy.validate("abcd1234").reason());
        assertEquals(PasswordPolicy.Reason.SEQUENTIAL, policy.validate("9876abcd").reason());
    }

    @Test
    void configurableCharacterRequirements() {
        PasswordPolicy strict = new PasswordPolicy(10, 20, true, true, true, true, true,
                true, false, 4, List.of());
        assertEquals(PasswordPolicy.Reason.MISSING_UPPERCASE, strict.validate("lower1234!").reason());
        assertEquals(PasswordPolicy.Reason.MISSING_LOWERCASE, strict.validate("UPPER1234!").reason());
        assertEquals(PasswordPolicy.Reason.MISSING_SPECIAL, strict.validate("Upper12345").reason());
        assertTrue(strict.validate("Upper1234!").valid());
    }

    @Test
    void repeatedAndSequentialSwitchesAreIndependent() {
        PasswordPolicy noRepeat = new PasswordPolicy(8, 64, true, true, false, false, false,
                false, false, 4, List.of());
        assertEquals(PasswordPolicy.Reason.REPEATED_CHARS, noRepeat.validate("aabbcc11").reason());
        assertTrue(noRepeat.validate("abcd1234").valid(), "关闭连续检测后允许 abcd");

        PasswordPolicy allowRepeat = new PasswordPolicy(8, 64, true, true, false, false, false,
                true, true, 3, List.of());
        assertEquals(PasswordPolicy.Reason.SEQUENTIAL, allowRepeat.validate("abc12345").reason());
        assertTrue(allowRepeat.validate("aabbcc11").valid());
    }

    @Test
    void lengthCountsUnicodeCodePoints() {
        PasswordPolicy policy = new PasswordPolicy(4, 4, false, false, false, false, false,
                true, false, 4, List.of());
        assertTrue(policy.validate("密码密码").valid());
        assertFalse(policy.validate("密码密码密").valid());
    }
}
