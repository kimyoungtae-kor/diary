package com.pdsdiary;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
class PdsAccounts implements UserDetailsService {
    private static final Pattern LOGIN_ID = Pattern.compile("[a-z0-9][a-z0-9._-]{2,63}");

    private final JdbcTemplate db;
    private final PasswordEncoder passwords;
    private final Clock clock;

    PdsAccounts(JdbcTemplate db, PasswordEncoder passwords, Clock clock) {
        this.db = db;
        this.passwords = passwords;
        this.clock = clock;
    }

    static String normalizeLoginId(String input) {
        return input == null ? "" : input.strip().toLowerCase(Locale.ROOT);
    }

    static boolean validLoginId(String loginId) {
        return LOGIN_ID.matcher(loginId).matches();
    }

    static boolean validPassword(String password) {
        return password != null && password.length() >= 12 && password.length() <= 128 && !password.isBlank();
    }

    void register(String loginId, String password) {
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        db.update("""
            INSERT INTO users (login_id, password_hash, auth_version, created_at, updated_at)
            VALUES (?, ?, 1, ?, ?)
            """, loginId, passwords.encode(password), now, now);
    }

    enum PasswordChangeResult { CHANGED, WRONG_PASSWORD, STALE_SESSION }

    PasswordChangeResult changePassword(PdsPrincipal principal, String currentPassword, String newPassword) {
        List<String> hashes = db.queryForList(
            "SELECT password_hash FROM users WHERE id = ? AND auth_version = ?",
            String.class, principal.userId(), principal.authVersion()
        );
        if (hashes.isEmpty()) return PasswordChangeResult.STALE_SESSION;
        if (!passwords.matches(currentPassword, hashes.getFirst())) return PasswordChangeResult.WRONG_PASSWORD;

        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        int updated = db.update("""
            UPDATE users
            SET password_hash = ?, auth_version = auth_version + 1, updated_at = ?
            WHERE id = ? AND auth_version = ?
            """, passwords.encode(newPassword), now, principal.userId(), principal.authVersion());
        return updated == 1 ? PasswordChangeResult.CHANGED : PasswordChangeResult.STALE_SESSION;
    }

    @Override
    public PdsPrincipal loadUserByUsername(String username) {
        String loginId = normalizeLoginId(username);
        if (!validLoginId(loginId)) throw new UsernameNotFoundException("Account not found");
        return db.query("""
            SELECT id, login_id, auth_version, password_hash FROM users WHERE login_id = ?
            """, (rs, row) -> new PdsPrincipal(
                rs.getLong("id"), rs.getString("login_id"), rs.getInt("auth_version"), rs.getString("password_hash")
            ), loginId).stream().findFirst().orElseThrow(() -> new UsernameNotFoundException("Account not found"));
    }

    boolean isCurrent(PdsPrincipal principal) {
        Integer count = db.queryForObject(
            "SELECT COUNT(*) FROM users WHERE id = ? AND auth_version = ?",
            Integer.class, principal.userId(), principal.authVersion()
        );
        return count != null && count == 1;
    }
}
