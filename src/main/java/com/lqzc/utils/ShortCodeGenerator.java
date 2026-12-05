package com.lqzc.utils;

import java.security.SecureRandom;

/**
 * URL 安全的 Base62 短链码与随机口令生成工具。
 */
public final class ShortCodeGenerator {

    private static final char[] BASE62 = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz".toCharArray();
    private static final SecureRandom RANDOM = new SecureRandom();

    public static final int DEFAULT_SHORT_CODE_LENGTH = 8;

    private ShortCodeGenerator() {
    }

    public static String generateShortCode() {
        return generateBase62(DEFAULT_SHORT_CODE_LENGTH);
    }

    public static String generateBase62(int length) {
        char[] buf = new char[length];
        for (int i = 0; i < length; i++) {
            buf[i] = BASE62[RANDOM.nextInt(BASE62.length)];
        }
        return new String(buf);
    }

    public static boolean isValidShortCode(String shortCode) {
        if (shortCode == null || shortCode.length() < 6 || shortCode.length() > 16) {
            return false;
        }
        for (int i = 0; i < shortCode.length(); i++) {
            char c = shortCode.charAt(i);
            boolean alphanumeric = (c >= '0' && c <= '9')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= 'a' && c <= 'z');
            if (!alphanumeric) {
                return false;
            }
        }
        return true;
    }
}
