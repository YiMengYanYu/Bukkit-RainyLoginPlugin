package com.rainy.login.protection;

import com.rainy.login.command.CommandArguments;
import com.rainy.login.config.MessageKey;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandAllowlistTest {

    @Test
    void expandsAliasesAndNormalizesCaseWhitespaceAndNamespace() {
        CommandAllowlist allowlist = new CommandAllowlist();
        allowlist.rebuild(List.of("login", "l", "reg"), token -> switch (token) {
            case "login", "l" -> List.of("login", "l");
            case "reg", "register" -> List.of("register", "reg");
            default -> List.of();
        });

        assertTrue(allowlist.isAllowedMessage("/login Rainy2026"));
        assertTrue(allowlist.isAllowedMessage("   /L   Rainy2026"));
        assertTrue(allowlist.isAllowedMessage("/minecraft:login Rainy2026"));
        assertTrue(allowlist.isAllowedMessage("/REG pass pass"));
        assertTrue(allowlist.isAllowedToken("REGISTER"));
        assertFalse(allowlist.isAllowedMessage("/logout"));
        assertFalse(allowlist.isAllowedMessage("/loginx Rainy2026"));
        assertFalse(allowlist.isAllowedMessage("/version"));
        assertFalse(allowlist.isAllowedMessage("   "));
    }

    @Test
    void extractionCannotBeBypassedByCaseOrLeadingSlash() {
        assertEquals("login", CommandAllowlist.extractCommandToken(" /LOGIN   password"));
        assertEquals("help", CommandAllowlist.extractCommandToken("/rainylogin:help"));
        assertEquals("op", CommandAllowlist.extractCommandToken("OP Steve"));
        assertEquals("", CommandAllowlist.normalize(null));
    }

    @Test
    void playerCommandArgumentCountsAreValidated() {
        assertNull(CommandArguments.usageError("login", 1));
        assertEquals(MessageKey.USAGE_LOGIN, CommandArguments.usageError("LOGIN", 0));
        assertEquals(MessageKey.USAGE_LOGIN, CommandArguments.usageError("login", 2));
        assertNull(CommandArguments.usageError("register", 2));
        assertNull(CommandArguments.usageError("register", 3));
        assertEquals(MessageKey.USAGE_REGISTER, CommandArguments.usageError("register", 1));
        assertEquals(MessageKey.USAGE_REGISTER, CommandArguments.usageError("register", 4));
        assertNull(CommandArguments.usageError("logout", 0));
        assertEquals(MessageKey.USAGE_LOGOUT, CommandArguments.usageError("logout", 1));
        assertNull(CommandArguments.usageError("changepassword", 3));
        assertEquals(MessageKey.USAGE_CHANGE_PASSWORD, CommandArguments.usageError("changepassword", 2));
        assertNull(CommandArguments.usageError("unknown", 99));
    }
}
