package com.rainy.login.security;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.InvalidKeySpecException;
import java.util.Base64;

/**
 * PBKDF2-HMAC-SHA256 密码哈希实现。
 * 每个密码使用独立 16 字节随机盐，输出 256 位派生密钥，格式自带迭代次数，便于未来升级参数。
 */
public final class PasswordHasher {

    public static final String PREFIX = "pbkdf2_sha256";
    private static final String ALGORITHM = "PBKDF2WithHmacSHA256";
    private static final int SALT_BYTES = 16;
    private static final int KEY_BITS = 256;
    private static final int MAX_ITERATIONS = 10_000_000;
    private static final Base64.Encoder ENCODER = Base64.getEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getDecoder();

    private final SecureRandom random = new SecureRandom();
    private volatile int iterations;

    public PasswordHasher(int iterations) {
        if (iterations < 1 || iterations > MAX_ITERATIONS) {
            throw new IllegalArgumentException("PBKDF2 迭代次数必须在 1-" + MAX_ITERATIONS + " 之间");
        }
        this.iterations = iterations;
    }

    public int iterations() {
        return iterations;
    }

    /**
     * 热重载时更新新密码与重新哈希使用的参数；旧哈希仍按自身记录的迭代次数验证。
     */
    public void setIterations(int iterations) {
        if (iterations < 1 || iterations > MAX_ITERATIONS) {
            throw new IllegalArgumentException("PBKDF2 迭代次数必须在 1-" + MAX_ITERATIONS + " 之间");
        }
        this.iterations = iterations;
    }

    public String hash(String password) {
        if (password == null) {
            throw new IllegalArgumentException("password 不能为空");
        }
        int currentIterations = iterations;
        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        char[] chars = password.toCharArray();
        PBEKeySpec spec = new PBEKeySpec(chars, salt, currentIterations, KEY_BITS);
        try {
            byte[] derived = SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).getEncoded();
            return PREFIX + "$" + currentIterations + "$" + ENCODER.encodeToString(salt)
                    + "$" + ENCODER.encodeToString(derived);
        } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
            throw new IllegalStateException("当前 Java 运行环境不支持 PBKDF2-HMAC-SHA256", e);
        } finally {
            spec.clearPassword();
            java.util.Arrays.fill(chars, '\0');
        }
    }

    public boolean verify(String password, String encoded) {
        if (password == null || encoded == null) {
            return false;
        }
        ParsedHash parsed = parse(encoded);
        if (parsed == null) {
            return false;
        }
        char[] chars = password.toCharArray();
        PBEKeySpec spec = new PBEKeySpec(chars, parsed.salt, parsed.iterations, KEY_BITS);
        try {
            byte[] derived = SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).getEncoded();
            return MessageDigest.isEqual(derived, parsed.hash);
        } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
            return false;
        } finally {
            spec.clearPassword();
            java.util.Arrays.fill(chars, '\0');
        }
    }

    public boolean isEncoded(String encoded) {
        return parse(encoded) != null;
    }

    public boolean needsRehash(String encoded) {
        ParsedHash parsed = parse(encoded);
        return parsed != null && parsed.iterations < iterations;
    }

    private static ParsedHash parse(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return null;
        }
        String[] parts = encoded.split("\\$", -1);
        if (parts.length != 4 || !PREFIX.equals(parts[0])) {
            return null;
        }
        int parsedIterations;
        try {
            parsedIterations = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return null;
        }
        if (parsedIterations < 1 || parsedIterations > MAX_ITERATIONS) {
            return null;
        }
        try {
            byte[] salt = DECODER.decode(parts[2]);
            byte[] hash = DECODER.decode(parts[3]);
            if (salt.length != SALT_BYTES || hash.length != KEY_BITS / 8) {
                return null;
            }
            return new ParsedHash(parsedIterations, salt, hash);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private record ParsedHash(int iterations, byte[] salt, byte[] hash) {
    }
}
