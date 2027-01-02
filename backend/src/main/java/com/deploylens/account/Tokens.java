package com.deploylens.account;

import com.deploylens.events.ApiKeys;
import java.security.SecureRandom;
import java.util.Base64;

final class Tokens {

    private static final SecureRandom RANDOM = new SecureRandom();

    private Tokens() {}

    static String random() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String token) {
        return ApiKeys.sha256(token);
    }
}
