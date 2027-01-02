package com.deploylens.account;

import com.deploylens.core.ApiException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Email verification and password reset. */
@Service
class Recovery {

    private record Account(UUID id, String email) {}

    private final JdbcClient db;
    private final PasswordEncoder passwords;
    private final Mailer mailer;

    Recovery(JdbcClient db, PasswordEncoder passwords, Mailer mailer) {
        this.db = db;
        this.passwords = passwords;
        this.mailer = mailer;
    }

    void sendVerification(UUID userId, String email) {
        mailer.send(email, "Verify your DeployLens email", "Confirm this address. The link works for 24 hours.",
                "verify/" + issue(userId, "VERIFY", "24 hours"));
    }

    /** Says nothing about whether the address is registered. */
    void sendReset(String email) {
        db.sql("select id, email from users where lower(email) = lower(?)").param(email.strip())
                .query(Account.class).optional().ifPresent(a -> mailer.send(a.email(), "Reset your DeployLens password",
                        "Set a new password. The link works for one hour. Ignore this if you did not ask for it.",
                        "reset/" + issue(a.id(), "RESET", "1 hour")));
    }

    private String issue(UUID userId, String purpose, String lifetime) {
        String token = Tokens.random();
        db.sql("delete from email_tokens where user_id = ? and purpose = ?").params(userId, purpose).update();
        db.sql("insert into email_tokens (token_hash, user_id, purpose, expires_at)"
                        + " values (?, ?, ?, now() + cast(? as interval))")
                .params(Tokens.hash(token), userId, purpose, lifetime).update();
        return token;
    }

    /** Deleting the token as it is read makes it single-use. */
    private UUID redeem(String token, String purpose) {
        Optional<UUID> user = db.sql(
                "delete from email_tokens where token_hash = ? and purpose = ? and expires_at > now() returning user_id")
                .params(Tokens.hash(token), purpose).query(UUID.class).optional();
        return user.orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "This link is invalid or has expired"));
    }

    @Transactional
    public void verify(String token) {
        db.sql("update users set email_verified_at = coalesce(email_verified_at, now()) where id = ?")
                .param(redeem(token, "VERIFY")).update();
    }

    @Transactional
    public void reset(String token, String password) {
        UUID userId = redeem(token, "RESET");
        // Receiving the link also proves the address.
        db.sql("update users set password_hash = ?, email_verified_at = coalesce(email_verified_at, now()) where id = ?")
                .params(passwords.encode(password), userId).update();
        // Whoever knew the old password is signed out.
        db.sql("delete from spring_session where principal_name = (select email from users where id = ?)")
                .param(userId).update();
    }

    boolean verified(UUID userId) {
        return db.sql("select email_verified_at is not null from users where id = ?").param(userId)
                .query(Boolean.class).optional().orElse(false);
    }
}
