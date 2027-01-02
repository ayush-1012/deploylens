package com.deploylens;

import static com.deploylens.Client.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.deploylens.core.Tenants;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;

class TenantIsolationTest extends IntegrationTest {

    @Autowired
    Tenants tenants;

    private UUID organisation(String email) {
        var client = Client.signedUp(port, email, email);
        return UUID.fromString(json(client.get("/api/me")).path("orgId").asString());
    }

    @Test
    void oneOrganisationCannotReadWriteOrDeleteAnothersData() {
        UUID alice = organisation("alice@tenant.test");
        UUID mallory = organisation("mallory@tenant.test");
        tenants.run(alice, () -> db.sql(
                "insert into repositories (org_id, installation_id, full_name) values (?, 1, 'alice/secret')")
                .param(alice).update());

        // No "where org_id" on purpose: the database does the filtering.
        assertThat(tenants.in(alice, () -> count())).isEqualTo(1);
        assertThat(tenants.in(mallory, () -> count())).isZero();
        assertThat(count()).as("no organisation set").isZero();
        assertThat(tenants.in(mallory, () -> db.sql("delete from repositories").update())).isZero();
        assertThatThrownBy(() -> tenants.run(mallory, () -> db.sql(
                "insert into repositories (org_id, installation_id, full_name) values (?, 2, 'alice/other')")
                .param(alice).update())).isInstanceOf(DataAccessException.class);
    }

    @Test
    void applicationRoleIsNotPrivileged() {
        assertThat(db.sql("select rolsuper or rolbypassrls from pg_roles where rolname = current_user")
                .query(Boolean.class).single()).isFalse();
    }

    /** Fails when a new table holds customer data but nobody protected it. */
    @Test
    void everyTableWithAnOrganisationColumnHasRowLevelSecurity() {
        assertThat(db.sql("""
                select c.relname from pg_class c
                join pg_attribute a on a.attrelid = c.oid and a.attname = 'org_id' and not a.attisdropped
                where c.relkind = 'r' and c.relnamespace = 'public'::regnamespace and not c.relrowsecurity""")
                .query(String.class).list())
                // Read during login, before an organisation is chosen.
                .containsExactly("memberships");
    }

    private int count() {
        return db.sql("select count(*) from repositories").query(Integer.class).single();
    }
}
