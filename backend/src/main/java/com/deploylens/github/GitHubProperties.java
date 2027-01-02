package com.deploylens.github;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.github")
record GitHubProperties(String apiUrl, String webUrl, String appSlug, String appId, String privateKey,
                        String clientId, String clientSecret, String webhookSecret) {

    boolean configured() {
        return !appId.isBlank() && !privateKey.isBlank() && !appSlug.isBlank()
                && !clientId.isBlank() && !clientSecret.isBlank();
    }
}
