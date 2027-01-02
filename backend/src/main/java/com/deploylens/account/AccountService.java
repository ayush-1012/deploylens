package com.deploylens.account;

import com.deploylens.core.ApiException;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {

    private final JdbcClient db;
    private final PasswordEncoder passwords;
    private final String dummyHash;

    AccountService(JdbcClient db, PasswordEncoder passwords) {
        this.db = db;
        this.passwords = passwords;
        this.dummyHash = passwords.encode("unused-password");
    }

    @Transactional
    public CurrentUser signUp(String email, String password, String organisation) {
        String normalised = email.strip().toLowerCase(Locale.ROOT);
        UUID userId = db.sql("insert into users (email, password_hash) values (?, ?) on conflict do nothing returning id")
                .params(normalised, passwords.encode(password))
                .query(UUID.class).optional()
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "That email is already registered"));
        UUID orgId = db.sql("insert into organisations (name) values (?) returning id")
                .param(organisation.strip()).query(UUID.class).single();
        db.sql("insert into memberships (org_id, user_id, role) values (?, ?, 'OWNER')").params(orgId, userId).update();
        return new CurrentUser(userId, orgId, normalised, organisation.strip(), "OWNER", false);
    }

    public Optional<CurrentUser> authenticate(String email, String password) {
        record Row(UUID userId, UUID orgId, String email, String organisation, String role, boolean verified, String hash) {}
        var row = db.sql("""
                select u.id as user_id, o.id as org_id, u.email, o.name as organisation, m.role,
                       u.email_verified_at is not null as verified, u.password_hash as hash
                from users u
                join memberships m on m.user_id = u.id
                join organisations o on o.id = m.org_id
                where lower(u.email) = lower(?)
                order by o.created_at limit 1""")
                .param(email.strip()).query(Row.class).optional();
        // Hash even when the user is unknown, so timing does not reveal which emails exist.
        boolean matches = passwords.matches(password, row.map(Row::hash).orElse(dummyHash));
        return row.filter(r -> matches)
                .map(r -> new CurrentUser(r.userId(), r.orgId(), r.email(), r.organisation(), r.role(), r.verified()));
    }

    public boolean passwordMatches(UUID userId, String password) {
        return passwords.matches(password, db.sql("select password_hash from users where id = ?")
                .param(userId).query(String.class).single());
    }

    /** Rows cascade from the organisation. Members left with no organisation are removed and signed out. */
    @Transactional
    public void deleteOrganisation(UUID orgId) {
        var members = db.sql("select user_id from memberships where org_id = ?").param(orgId).query(UUID.class).list();
        db.sql("delete from organisations where id = ?").param(orgId).update();
        for (UUID member : members) {
            db.sql("delete from spring_session where principal_name in (select email from users where id = ?)")
                    .param(member).update();
            db.sql("delete from users where id = ? and not exists (select 1 from memberships where user_id = ?)")
                    .params(member, member).update();
        }
    }
}
