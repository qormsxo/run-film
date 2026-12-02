package dev.runfilm.film.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 편집 토큰과 공개 slug를 만든다.
 *
 * <p>편집 토큰은 256비트 난수라서 무차별 대입이 불가능하므로, 느린 해시(BCrypt) 대신 SHA-256 해시만 저장한다.
 * 비교는 상수 시간으로 한다.
 */
public final class EditTokens {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String SLUG_ALPHABET = "abcdefghijkmnopqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    public static final int SLUG_LENGTH = 10;

    private EditTokens() {
    }

    public static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** 헷갈리는 글자(0, O, 1, l, I)를 뺀 10자. 약 58비트. */
    public static String newSlug() {
        StringBuilder slug = new StringBuilder(SLUG_LENGTH);
        for (int i = 0; i < SLUG_LENGTH; i++) {
            slug.append(SLUG_ALPHABET.charAt(RANDOM.nextInt(SLUG_ALPHABET.length())));
        }
        return slug.toString();
    }

    public static boolean looksLikeSlug(String value) {
        return value != null && value.length() == SLUG_LENGTH && value.chars().allMatch(c -> SLUG_ALPHABET.indexOf(c) >= 0);
    }

    public static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static boolean matches(String token, String expectedHash) {
        if (token == null || token.isBlank() || expectedHash == null) {
            return false;
        }
        return MessageDigest.isEqual(
                hash(token).getBytes(StandardCharsets.US_ASCII),
                expectedHash.getBytes(StandardCharsets.US_ASCII));
    }
}
