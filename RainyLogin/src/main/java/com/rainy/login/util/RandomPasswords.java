package com.rainy.login.util;

import com.rainy.login.security.PasswordPolicy;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 管理员重置密码用临时密码生成器。同时包含大小写字母、数字与特殊字符，并满足当前策略。
 */
public final class RandomPasswords {

    private static final String UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final String LOWER = "abcdefghijkmnopqrstuvwxyz";
    private static final String DIGIT = "23456789";
    private static final String SPECIAL = "!@#$%^&*-_=+";
    private static final SecureRandom RANDOM = new SecureRandom();

    private RandomPasswords() {
    }

    public static String generate(PasswordPolicy policy) {
        int length = Math.max(14, policy.minLength());
        length = Math.min(length, Math.max(policy.maxLength(), 4));
        String result = "";
        for (int attempt = 0; attempt < 100; attempt++) {
            List<Character> chars = new ArrayList<>(length);
            chars.add(pick(UPPER));
            chars.add(pick(LOWER));
            chars.add(pick(DIGIT));
            chars.add(pick(SPECIAL));
            String all = UPPER + LOWER + DIGIT + SPECIAL;
            while (chars.size() < length) {
                chars.add(pick(all));
            }
            Collections.shuffle(chars, RANDOM);
            StringBuilder builder = new StringBuilder(length);
            for (Character c : chars) {
                builder.append(c);
            }
            result = builder.toString();
            if (policy.validate(result).valid()) {
                return result;
            }
        }
        return result;
    }

    private static char pick(String alphabet) {
        return alphabet.charAt(RANDOM.nextInt(alphabet.length()));
    }
}
