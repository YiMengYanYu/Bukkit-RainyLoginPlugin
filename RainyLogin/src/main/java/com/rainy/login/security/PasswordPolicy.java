package com.rainy.login.security;

import org.bukkit.configuration.file.YamlConfiguration;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 可配置的密码策略。纯 Java 实现，不依赖 Bukkit 玩家对象。
 */
public final class PasswordPolicy {

    public enum Reason {
        OK,
        TOO_SHORT,
        TOO_LONG,
        MISSING_DIGIT,
        MISSING_LETTER,
        MISSING_UPPERCASE,
        MISSING_LOWERCASE,
        MISSING_SPECIAL,
        REPEATED_CHARS,
        SEQUENTIAL,
        BANNED
    }

    public record Result(Reason reason, int minLength, int maxLength, int sequentialLength) {
        public boolean valid() {
            return reason == Reason.OK;
        }
    }

    private final int minLength;
    private final int maxLength;
    private final boolean requireDigit;
    private final boolean requireLetter;
    private final boolean requireUppercase;
    private final boolean requireLowercase;
    private final boolean requireSpecial;
    private final boolean allowRepeatedCharacters;
    private final boolean checkSequential;
    private final int sequentialLength;
    private final Set<String> bannedPasswords;

    public PasswordPolicy(int minLength, int maxLength, boolean requireDigit, boolean requireLetter,
                          boolean requireUppercase, boolean requireLowercase, boolean requireSpecial,
                          boolean allowRepeatedCharacters, boolean checkSequential,
                          int sequentialLength, Collection<String> bannedPasswords) {
        this.minLength = minLength;
        this.maxLength = maxLength;
        this.requireDigit = requireDigit;
        this.requireLetter = requireLetter;
        this.requireUppercase = requireUppercase;
        this.requireLowercase = requireLowercase;
        this.requireSpecial = requireSpecial;
        this.allowRepeatedCharacters = allowRepeatedCharacters;
        this.checkSequential = checkSequential;
        this.sequentialLength = sequentialLength;
        Set<String> banned = new HashSet<>();
        if (bannedPasswords != null) {
            for (String value : bannedPasswords) {
                if (value != null && !value.isBlank()) {
                    banned.add(value.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        this.bannedPasswords = Set.copyOf(banned);
    }

    public static PasswordPolicy defaults() {
        return new PasswordPolicy(8, 64, true, true, false, false, false, true, true, 4,
                List.of("12345678", "123456789", "password", "password123", "qwerty123",
                        "admin123", "abc123456", "aa123456"));
    }

    public int minLength() {
        return minLength;
    }

    public int maxLength() {
        return maxLength;
    }

    public static PasswordPolicy load(YamlConfiguration yaml, Collection<String> warnings) {
        int min = yaml.getInt("min-length", 8);
        if (min < 1 || min > 256) {
            warnings.add("password-policy.yml: min-length 超出 1-256，已回退为 8");
            min = 8;
        }
        int max = yaml.getInt("max-length", 64);
        if (max < min || max > 1024) {
            warnings.add("password-policy.yml: max-length 非法，已回退为 " + Math.max(64, min));
            max = Math.max(64, min);
        }
        int sequentialLength = yaml.getInt("sequential-length", 4);
        if (sequentialLength < 3 || sequentialLength > 64) {
            warnings.add("password-policy.yml: sequential-length 超出 3-64，已回退为 4");
            sequentialLength = 4;
        }
        List<String> banned = new ArrayList<>();
        if (yaml.isList("banned-passwords")) {
            for (String value : yaml.getStringList("banned-passwords")) {
                if (value != null && !value.isBlank()) {
                    banned.add(value.trim());
                }
            }
        } else if (yaml.contains("banned-passwords")) {
            warnings.add("password-policy.yml: banned-passwords 应为字符串列表，已忽略");
        }
        return new PasswordPolicy(
                min,
                max,
                yaml.getBoolean("require-digit", true),
                yaml.getBoolean("require-letter", true),
                yaml.getBoolean("require-uppercase", false),
                yaml.getBoolean("require-lowercase", false),
                yaml.getBoolean("require-special", false),
                yaml.getBoolean("allow-repeated-characters", true),
                yaml.getBoolean("check-sequential", true),
                sequentialLength,
                banned
        );
    }

    public Result validate(String password) {
        int length = password == null ? 0 : password.codePointCount(0, password.length());
        if (length < minLength) {
            return new Result(Reason.TOO_SHORT, minLength, maxLength, sequentialLength);
        }
        if (length > maxLength) {
            return new Result(Reason.TOO_LONG, minLength, maxLength, sequentialLength);
        }
        if (password == null || password.isBlank()) {
            return new Result(Reason.TOO_SHORT, minLength, maxLength, sequentialLength);
        }
        if (bannedPasswords.contains(password.toLowerCase(Locale.ROOT))) {
            return new Result(Reason.BANNED, minLength, maxLength, sequentialLength);
        }

        boolean hasDigit = false;
        boolean hasLetter = false;
        boolean hasUpper = false;
        boolean hasLower = false;
        boolean hasSpecial = false;
        int previous = -1;
        boolean repeated = false;
        for (int i = 0; i < password.length(); ) {
            int cp = password.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isDigit(cp)) {
                hasDigit = true;
            } else if (Character.isLetter(cp)) {
                hasLetter = true;
                if (Character.isUpperCase(cp)) {
                    hasUpper = true;
                }
                if (Character.isLowerCase(cp)) {
                    hasLower = true;
                }
            } else {
                hasSpecial = true;
            }
            if (cp == previous) {
                repeated = true;
            }
            previous = cp;
        }
        if (requireDigit && !hasDigit) {
            return new Result(Reason.MISSING_DIGIT, minLength, maxLength, sequentialLength);
        }
        if (requireLetter && !hasLetter) {
            return new Result(Reason.MISSING_LETTER, minLength, maxLength, sequentialLength);
        }
        if (requireUppercase && !hasUpper) {
            return new Result(Reason.MISSING_UPPERCASE, minLength, maxLength, sequentialLength);
        }
        if (requireLowercase && !hasLower) {
            return new Result(Reason.MISSING_LOWERCASE, minLength, maxLength, sequentialLength);
        }
        if (requireSpecial && !hasSpecial) {
            return new Result(Reason.MISSING_SPECIAL, minLength, maxLength, sequentialLength);
        }
        if (!allowRepeatedCharacters && repeated) {
            return new Result(Reason.REPEATED_CHARS, minLength, maxLength, sequentialLength);
        }
        if (checkSequential && containsSequential(password, sequentialLength)) {
            return new Result(Reason.SEQUENTIAL, minLength, maxLength, sequentialLength);
        }
        return new Result(Reason.OK, minLength, maxLength, sequentialLength);
    }

    private static boolean containsSequential(String password, int needed) {
        int run = 1;
        int previous = -1;
        for (int i = 0; i < password.length(); ) {
            int cp = password.codePointAt(i);
            i += Character.charCount(cp);
            if (!isAsciiAlphaNumeric(cp)) {
                run = 1;
                previous = -1;
                continue;
            }
            int normalized = normalize(cp);
            if (previous >= 0 && sameClass(previous, normalized) && Math.abs(normalized - previous) == 1) {
                run++;
                if (run >= needed) {
                    return true;
                }
            } else {
                run = 1;
            }
            previous = normalized;
        }
        return false;
    }

    private static boolean isAsciiAlphaNumeric(int cp) {
        return (cp >= '0' && cp <= '9') || (cp >= 'a' && cp <= 'z') || (cp >= 'A' && cp <= 'Z');
    }

    private static int normalize(int cp) {
        if (cp >= 'A' && cp <= 'Z') {
            return Character.toLowerCase(cp);
        }
        return cp;
    }

    private static boolean sameClass(int a, int b) {
        return (a >= '0' && a <= '9') == (b >= '0' && b <= '9');
    }
}
