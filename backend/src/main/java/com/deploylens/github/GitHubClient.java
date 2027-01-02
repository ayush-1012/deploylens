package com.deploylens.github;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Read-only calls as a GitHub App. Installation tokens live an hour and are never stored. */
@Component
@EnableConfigurationProperties(GitHubProperties.class)
class GitHubClient {

    private final GitHubProperties github;
    private final JsonMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    GitHubClient(GitHubProperties github, JsonMapper json) {
        this.github = github;
        this.json = json;
    }

    String installationToken(long installationId) {
        return send(api("/app/installations/" + installationId + "/access_tokens", appJwt())
                .POST(HttpRequest.BodyPublishers.noBody())).path("token").asString("");
    }

    JsonNode get(String path, String token) {
        return send(api(path, token).GET());
    }

    /** Exchanges the code from the install redirect for a token that acts as that user. */
    String userToken(String code) {
        String form = "client_id=" + encode(github.clientId()) + "&client_secret=" + encode(github.clientSecret())
                + "&code=" + encode(code);
        return send(HttpRequest.newBuilder(URI.create(github.webUrl() + "/login/oauth/access_token"))
                .header("Accept", "application/json").header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))).path("access_token").asString("");
    }

    private HttpRequest.Builder api(String path, String token) {
        return HttpRequest.newBuilder(URI.create(github.apiUrl() + path))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "deploylens");
    }

    private JsonNode send(HttpRequest.Builder request) {
        try {
            var response = http.send(request.timeout(Duration.ofSeconds(30)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 300) {
                throw new IllegalStateException("GitHub answered " + response.statusCode() + " for "
                        + response.request().uri().getPath());
            }
            return json.readTree(response.body());
        } catch (IOException e) {
            throw new IllegalStateException("GitHub is unreachable", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private String appJwt() {
        long now = Instant.now().getEpochSecond();
        var encoder = Base64.getUrlEncoder().withoutPadding();
        String unsigned = encoder.encodeToString("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8))
                + "." + encoder.encodeToString(json.writeValueAsBytes(java.util.Map.of(
                        "iat", now - 60, "exp", now + 540, "iss", github.appId())));
        try {
            var signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(privateKey(github.privateKey()));
            signature.update(unsigned.getBytes(StandardCharsets.UTF_8));
            return unsigned + "." + encoder.encodeToString(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The GitHub App private key is not usable", e);
        }
    }

    /** GitHub issues PKCS#1 keys; Java reads PKCS#8, which is the same key in a wrapper. */
    static PrivateKey privateKey(String pem) throws GeneralSecurityException {
        boolean pkcs1 = pem.contains("BEGIN RSA PRIVATE KEY");
        byte[] der = Base64.getMimeDecoder().decode(pem.replaceAll("-----[A-Z ]+-----", "").replace("\\n", "\n"));
        if (pkcs1) {
            byte[] algorithm = {0x02, 0x01, 0x00, 0x30, 0x0d, 0x06, 0x09, 0x2a, (byte) 0x86, 0x48, (byte) 0x86,
                    (byte) 0xf7, 0x0d, 0x01, 0x01, 0x01, 0x05, 0x00};
            der = der(0x30, concat(algorithm, der(0x04, der)));
        }
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
    }

    private static byte[] der(int tag, byte[] content) {
        var out = new ByteArrayOutputStream();
        out.write(tag);
        if (content.length < 128) {
            out.write(content.length);
        } else {
            int bytes = content.length > 0xffff ? 3 : content.length > 0xff ? 2 : 1;
            out.write(0x80 | bytes);
            for (int i = bytes - 1; i >= 0; i--) {
                out.write(content.length >> (8 * i));
            }
        }
        out.writeBytes(content);
        return out.toByteArray();
    }

    private static byte[] concat(byte[] a, byte[] b) {
        var out = new ByteArrayOutputStream();
        out.writeBytes(a);
        out.writeBytes(b);
        return out.toByteArray();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
