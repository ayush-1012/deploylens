package com.deploylens.core;

import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The only way to reach customer data. Runs work in a transaction that is bound to one
 * organisation; PostgreSQL row-level security hides every other organisation's rows.
 */
@Component
public class Tenants {

    private final TransactionTemplate tx;
    private final JdbcClient db;

    Tenants(PlatformTransactionManager transactions, JdbcClient db) {
        this.tx = new TransactionTemplate(transactions);
        this.db = db;
    }

    public <T> T in(UUID orgId, Supplier<T> work) {
        return tx.execute(status -> {
            // Transaction-local, so a pooled connection never carries it to the next request.
            db.sql("select set_config('app.org_id', ?, true)").param(orgId.toString()).query(String.class).single();
            return work.get();
        });
    }

    public void run(UUID orgId, Runnable work) {
        in(orgId, () -> {
            work.run();
            return null;
        });
    }
}
