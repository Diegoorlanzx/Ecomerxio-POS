package com.tiendaposs.auth;

import com.tiendaposs.common.ApiException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

public final class Passwords {

    private static final SecureRandom RANDOM = new SecureRandom();

    private Passwords() {
    }

    /** Mínimo 8 caracteres con al menos una letra y un número. */
    public static void validate(String field, String password) {
        if (password == null || password.length() < 8) {
            throw ApiException.field(field, "debe tener al menos 8 caracteres");
        }
        if (password.length() > 72) {
            throw ApiException.field(field, "es demasiado larga (máximo 72 caracteres)");
        }
        if (!password.matches(".*[A-Za-zÁÉÍÓÚáéíóúÑñ].*") || !password.matches(".*\\d.*")) {
            throw ApiException.field(field, "debe tener letras y números");
        }
    }

    /** PIN de 4 a 6 números que no sea obvio (1111, 1234, 9876…). */
    public static void validatePin(String field, String pin) {
        if (pin == null || !pin.matches("[0-9]{4,6}")) throw ApiException.field(field, "debe tener de 4 a 6 números");
        if (pin.chars().distinct().count() == 1 || "0123456789".contains(pin) || "9876543210".contains(pin)) {
            throw ApiException.field(field, "es demasiado fácil de adivinar");
        }
    }

    /** PIN de 4 números al azar que pasa {@link #validatePin}. */
    public static String randomPin() {
        while (true) {
            String p = String.format("%04d", RANDOM.nextInt(10_000));
            try {
                validatePin("pin", p);
                return p;
            } catch (ApiException e) {
                // obvio: se sortea otro
            }
        }
    }

    public static String randomToken() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    public static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
