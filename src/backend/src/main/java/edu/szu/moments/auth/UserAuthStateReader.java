package edu.szu.moments.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** Reads the current authentication state with one primary-key query per request. */
@Component
final class UserAuthStateReader {
    private final JdbcTemplate db;

    UserAuthStateReader(JdbcTemplate db) {
        this.db = db;
    }

    Optional<UserAuthState> findById(long id) {
        return db.query("""
                SELECT account, nickname, role, status, token_version, avatar_key
                FROM users WHERE id = ?
                """, ps -> ps.setLong(1, id), rs -> {
            if (!rs.next()) return Optional.empty();
            return Optional.of(new UserAuthState(id, rs.getString("account"), rs.getString("nickname"),
                    UserAccount.Role.valueOf(rs.getString("role")), UserAccount.Status.valueOf(rs.getString("status")),
                    rs.getInt("token_version"), rs.getString("avatar_key")));
        });
    }
}
