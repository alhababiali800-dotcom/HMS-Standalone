package utils;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.SecureRandom;
import java.util.Base64;

/** PBKDF2 password hashing; plaintext passwords are never written to disk. */
public final class PasswordSecurity {
    private static final int ITERATIONS = 210_000;
    private static final int KEY_BITS = 256;
    private static final SecureRandom RANDOM = new SecureRandom();
    private PasswordSecurity() { }

    public record Hash(String salt, String value) { }

    public static Hash hash(char[] password) {
        byte[] salt = new byte[16]; RANDOM.nextBytes(salt);
        return new Hash(Base64.getEncoder().encodeToString(salt), derive(password, salt));
    }

    public static boolean verify(char[] password, String saltText, String expected) {
        try {
            byte[] salt = Base64.getDecoder().decode(saltText);
            byte[] actual = Base64.getDecoder().decode(deriveBytes(password, salt));
            byte[] wanted = Base64.getDecoder().decode(expected);
            return java.security.MessageDigest.isEqual(actual, wanted);
        } catch (IllegalArgumentException ex) { return false; }
    }

    private static String derive(char[] password, byte[] salt) {
        return deriveBytes(password, salt);
    }
    private static String deriveBytes(char[] password, byte[] salt) {
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, KEY_BITS);
        try {
            byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return Base64.getEncoder().encodeToString(key);
        } catch (java.security.GeneralSecurityException ex) { throw new IllegalStateException("Password hashing is unavailable.", ex); }
        finally { spec.clearPassword(); }
    }
}
