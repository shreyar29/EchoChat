package com.echochat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Thread-safe, server-side user repository persisted to {@code users.txt}.
 *
 * <p>Stores salted PBKDF2 password hashes. Legacy plaintext lines
 * ({@code username,password}) are automatically migrated to PBKDF2 hashes on
 * successful login.</p>
 */
public class UserStore {
    private static final int MIN_PASSWORD_LENGTH = 4;

    private final Path storagePath;
    private final Map<String, String> users = new LinkedHashMap<>();

    public UserStore(Path storagePath) {
        this.storagePath = storagePath;
        load();
    }

    public synchronized AuthResult register(String username, String password) {
        if (!Protocol.isValidUsername(username)) {
            return AuthResult.failure("Username must be 3-24 chars (letters, digits, ., _, -).");
        }
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            return AuthResult.failure("Password must be at least " + MIN_PASSWORD_LENGTH + " characters.");
        }
        if (findCanonicalKey(username) != null) {
            return AuthResult.failure("Username is already registered.");
        }

        users.put(username, PasswordHasher.hash(password));
        try {
            persist();
            return AuthResult.success(username);
        } catch (IOException e) {
            users.remove(username);
            return AuthResult.failure("Server failed to save account.");
        }
    }

    public synchronized AuthResult authenticate(String username, String password) {
        if (username == null || password == null) {
            return AuthResult.failure("Invalid credentials.");
        }
        String canonical = findCanonicalKey(username);
        if (canonical == null) {
            return AuthResult.failure("Invalid username or password.");
        }

        String stored = users.get(canonical);
        if (PasswordHasher.isHashed(stored)) {
            if (PasswordHasher.verify(password, stored)) {
                return AuthResult.success(canonical);
            }
            return AuthResult.failure("Invalid username or password.");
        }

        // One-time migration for legacy plaintext users.txt records
        boolean matches = MessageDigest.isEqual(
                stored.getBytes(StandardCharsets.UTF_8),
                password.getBytes(StandardCharsets.UTF_8));
        if (!matches) {
            return AuthResult.failure("Invalid username or password.");
        }

        users.put(canonical, PasswordHasher.hash(password));
        try {
            persist();
        } catch (IOException e) {
            System.err.println("[WARN] Failed to persist migrated hash for " + canonical + ": " + e.getMessage());
        }
        return AuthResult.success(canonical);
    }

    private String findCanonicalKey(String username) {
        for (String key : users.keySet()) {
            if (key.equalsIgnoreCase(username)) {
                return key;
            }
        }
        return null;
    }

    private void load() {
        if (!Files.exists(storagePath)) {
            return;
        }
        try {
            List<String> lines = Files.readAllLines(storagePath, StandardCharsets.UTF_8);
            for (String raw : lines) {
                String line = raw.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] parts = line.split(",", 2);
                if (parts.length == 2 && !parts[0].trim().isEmpty()) {
                    users.put(parts[0].trim(), parts[1]);
                }
            }
        } catch (IOException e) {
            System.err.println("[WARN] Could not load users from " + storagePath + ": " + e.getMessage());
        }
    }

    private void persist() throws IOException {
        Path parent = storagePath.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : users.entrySet()) {
            sb.append(entry.getKey()).append(',').append(entry.getValue()).append(System.lineSeparator());
        }
        Path tempFile = storagePath.resolveSibling(storagePath.getFileName() + ".tmp");
        Files.writeString(tempFile, sb.toString(), StandardCharsets.UTF_8);
        try {
            Files.move(tempFile, storagePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tempFile, storagePath, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static final class AuthResult {
        private final boolean ok;
        private final String username;
        private final String error;

        private AuthResult(boolean ok, String username, String error) {
            this.ok = ok;
            this.username = username;
            this.error = error;
        }

        public static AuthResult success(String username) {
            return new AuthResult(true, username, null);
        }

        public static AuthResult failure(String error) {
            return new AuthResult(false, null, error);
        }

        public boolean isOk() {
            return ok;
        }

        public String getUsername() {
            return username;
        }

        public String getError() {
            return error;
        }
    }
}
