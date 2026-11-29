package org.example;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

public class Crypto {
    private static final int IV_SIZE = 12;
    private static final int TAG_BITS = 128;
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public Crypto(String passphrase) throws GeneralSecurityException {
        // Every peer must get the same key, so the salt is the same for all of them.
        byte[] salt = "LANCHAT2-private".getBytes(StandardCharsets.UTF_8);
        PBEKeySpec spec = new PBEKeySpec(passphrase.toCharArray(), salt, 600_000, 256);
        SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        key = new SecretKeySpec(factory.generateSecret(spec).getEncoded(), "AES");
    }

    // Returns Base64 of: IV + ciphertext + authentication tag.
    public String encrypt(String text, String header) throws GeneralSecurityException {
        byte[] iv = new byte[IV_SIZE];
        random.nextBytes(iv); // A new IV for every message.
        Cipher cipher = createCipher(Cipher.ENCRYPT_MODE, iv, header);
        byte[] encrypted = cipher.doFinal(text.getBytes(StandardCharsets.UTF_8));

        byte[] result = Arrays.copyOf(iv, IV_SIZE + encrypted.length);
        System.arraycopy(encrypted, 0, result, IV_SIZE, encrypted.length);
        return Base64.getEncoder().encodeToString(result);
    }

    // Fails if the key is wrong or if the message or header was changed.
    public String decrypt(String encoded, String header) throws GeneralSecurityException {
        byte[] data;
        try {
            data = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("Invalid Base64", e);
        }
        if (data.length < IV_SIZE + TAG_BITS / 8) {
            throw new GeneralSecurityException("Encrypted data is too short");
        }
        Cipher cipher = createCipher(Cipher.DECRYPT_MODE, Arrays.copyOf(data, IV_SIZE), header);
        byte[] text = cipher.doFinal(data, IV_SIZE, data.length - IV_SIZE);
        return new String(text, StandardCharsets.UTF_8);
    }

    private Cipher createCipher(int mode, byte[] iv, String header)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, iv));
        // The header is not encrypted, but it is protected against changes.
        cipher.updateAAD(header.getBytes(StandardCharsets.UTF_8));
        return cipher;
    }
}