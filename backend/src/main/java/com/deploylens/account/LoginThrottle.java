package com.deploylens.account;

import com.deploylens.core.ApiException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Slows password guessing. */
// ponytail: counts per instance and in memory; move to the database or a WAF rule when running several instances.
@Component
class LoginThrottle {

    private static final int MAX_FAILURES = 10;
    private static final Duration WINDOW = Duration.ofMinutes(15);

    private record Failures(int count, Instant since) {}

    private final ConcurrentHashMap<String, Failures> failures = new ConcurrentHashMap<>();

    void check(String key) {
        var f = failures.get(key);
        if (f != null && f.count() >= MAX_FAILURES && f.since().plus(WINDOW).isAfter(Instant.now())) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts. Try again later.");
        }
    }

    void failed(String key) {
        if (failures.size() > 10_000) {
            failures.values().removeIf(f -> f.since().plus(WINDOW).isBefore(Instant.now()));
        }
        failures.merge(key, new Failures(1, Instant.now()), (old, one) ->
                old.since().plus(WINDOW).isBefore(Instant.now()) ? one : new Failures(old.count() + 1, old.since()));
    }

    void succeeded(String key) {
        failures.remove(key);
    }
}
