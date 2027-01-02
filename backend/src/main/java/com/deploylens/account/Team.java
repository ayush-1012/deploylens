package com.deploylens.account;

import com.deploylens.core.ApiException;
import com.deploylens.core.Tenants;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Members and invitations. The memberships table has no row-level security, so every query names the organisation. */
@Service
class Team {

    record Member(UUID userId, String email, String role) {}

    record Invite(UUID id, String email, String role, Instant expiresAt) {}

    private final JdbcClient db;
    private final Tenants tenants;
    private final PasswordEncoder passwords;
    private final Mailer mailer;

    Team(JdbcClient db, Tenants tenants, PasswordEncoder passwords, Mailer mailer) {
        this.db = db;
        this.tenants = tenants;
        this.passwords = passwords;
        this.mailer = mailer;
    }

    List<Member> members(UUID orgId) {
        return db.sql("""
                select u.id as user_id, u.email, m.role from memberships m join users u on u.id = m.user_id
                where m.org_id = ? order by u.email""").param(orgId).query(Member.class).list();
    }

    List<Invite> invites(UUID orgId) {
        return tenants.in(orgId, () -> db.sql(
                "select id, email, role, expires_at from invites where expires_at > now() order by email")
                .query(Invite.class).list());
    }

    void invite(CurrentUser owner, String email, String role) {
        String address = email.strip().toLowerCase(Locale.ROOT);
        if (exists(address)) {
            throw new ApiException(HttpStatus.CONFLICT, "That person already has a DeployLens account");
        }
        String token = Tokens.random();
        tenants.run(owner.orgId(), () -> db.sql("""
                insert into invites (org_id, email, role, token_hash, expires_at)
                values (?, ?, ?, ?, now() + interval '7 days')
                on conflict (org_id, email) do update set role = excluded.role,
                    token_hash = excluded.token_hash, expires_at = excluded.expires_at""")
                .params(owner.orgId(), address, role, Tokens.hash(token)).update());
        mailer.send(address, "You are invited to " + owner.organisation() + " on DeployLens",
                owner.email() + " invited you. The link works for 7 days.", "invite/" + token);
    }

    void withdraw(UUID orgId, UUID inviteId) {
        tenants.run(orgId, () -> db.sql("delete from invites where id = ?").param(inviteId).update());
    }

    CurrentUser accept(String token, String password) {
        var invalid = new ApiException(HttpStatus.BAD_REQUEST, "This invitation is invalid or has expired");
        UUID orgId = db.sql("select o from (select resolve_invite(?) as o) r where o is not null")
                .param(Tokens.hash(token)).query(UUID.class).optional().orElseThrow(() -> invalid);
        return tenants.in(orgId, () -> {
            record Accepted(String email, String role, String organisation) {}
            var invite = db.sql("""
                    delete from invites i using organisations o
                    where i.token_hash = ? and o.id = i.org_id
                    returning i.email, i.role, o.name as organisation""")
                    .param(Tokens.hash(token)).query(Accepted.class).optional().orElseThrow(() -> invalid);
            // Opening the emailed link proves the address.
            UUID userId = db.sql("""
                    insert into users (email, password_hash, email_verified_at) values (?, ?, now())
                    on conflict do nothing returning id""")
                    .params(invite.email(), passwords.encode(password)).query(UUID.class).optional()
                    .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, "That email is already registered"));
            db.sql("insert into memberships (org_id, user_id, role) values (?, ?, ?)")
                    .params(orgId, userId, invite.role()).update();
            return new CurrentUser(userId, orgId, invite.email(), invite.organisation(), invite.role(), true);
        });
    }

    @Transactional
    public void changeRole(UUID orgId, UUID userId, String role) {
        requireAnotherOwner(orgId, userId, role);
        db.sql("update memberships set role = ? where org_id = ? and user_id = ?").params(role, orgId, userId).update();
        signOut(userId); // the session holds the old role
    }

    @Transactional
    public void remove(UUID orgId, UUID userId) {
        requireAnotherOwner(orgId, userId, "MEMBER");
        if (db.sql("delete from memberships where org_id = ? and user_id = ?").params(orgId, userId).update() == 0) {
            return;
        }
        signOut(userId);
        db.sql("delete from users where id = ? and not exists (select 1 from memberships where user_id = ?)")
                .params(userId, userId).update();
    }

    /** An organisation must never be left without an owner. */
    private void requireAnotherOwner(UUID orgId, UUID userId, String newRole) {
        if (newRole.equals("OWNER")) {
            return;
        }
        // Locked, so two owners cannot remove each other at the same moment.
        var owners = db.sql("select user_id from memberships where org_id = ? and role = 'OWNER' for update")
                .param(orgId).query(UUID.class).list();
        if (owners.equals(List.of(userId))) {
            throw new ApiException(HttpStatus.CONFLICT, "Make someone else an owner first");
        }
    }

    private boolean exists(String email) {
        return db.sql("select exists (select 1 from users where lower(email) = ?)").param(email)
                .query(Boolean.class).single();
    }

    private void signOut(UUID userId) {
        db.sql("delete from spring_session where principal_name = (select email from users where id = ?)")
                .param(userId).update();
    }
}
