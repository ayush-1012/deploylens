package com.deploylens.github;

import com.deploylens.account.CurrentUser;
import com.deploylens.core.ApiException;
import com.deploylens.core.Tenants;
import com.deploylens.jobs.Job;
import com.deploylens.jobs.JobQueue;
import jakarta.servlet.http.HttpSession;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
class RepositoryController {

    record Repository(UUID id, String fullName, Instant connectedAt) {}

    private static final String STATE = "github.state";

    private final GitHubProperties github;
    private final GitHubClient client;
    private final Tenants tenants;
    private final JdbcClient db;
    private final JobQueue queue;

    RepositoryController(GitHubProperties github, GitHubClient client, Tenants tenants, JdbcClient db, JobQueue queue) {
        this.github = github;
        this.client = client;
        this.tenants = tenants;
        this.db = db;
        this.queue = queue;
    }

    @GetMapping("/api/repositories")
    Map<String, Object> list(@AuthenticationPrincipal CurrentUser user) {
        List<Repository> repositories = tenants.in(user.orgId(), () -> db.sql(
                "select id, full_name, connected_at from repositories order by full_name")
                .query(Repository.class).list());
        return Map.of("githubConfigured", github.configured(), "repositories", repositories);
    }

    @GetMapping("/api/github/connect")
    @PreAuthorize("hasRole('OWNER')")
    Map<String, String> connect(HttpSession session) {
        if (!github.configured()) {
            throw new ApiException(HttpStatus.CONFLICT, "The GitHub App is not configured on this server");
        }
        String state = UUID.randomUUID().toString();
        session.setAttribute(STATE, state);
        return Map.of("url", github.webUrl() + "/apps/" + github.appSlug() + "/installations/new?state=" + state);
    }

    /**
     * Where GitHub sends the user after installing the App. The installation id in the address can be
     * typed by anyone, so it is accepted only if GitHub says this user has access to it.
     */
    @GetMapping("/api/github/callback")
    @PreAuthorize("hasRole('OWNER')")
    ResponseEntity<Void> callback(@AuthenticationPrincipal CurrentUser user, HttpSession session,
                                  @RequestParam("installation_id") long installationId,
                                  @RequestParam String code, @RequestParam String state) {
        if (!state.equals(session.getAttribute(STATE))) {
            throw new ApiException(HttpStatus.FORBIDDEN, "This link has expired. Start again from Settings.");
        }
        session.removeAttribute(STATE);
        String userToken = client.userToken(code);
        boolean theirs = false;
        for (JsonNode installation : client.get("/user/installations?per_page=100", userToken).path("installations")) {
            theirs |= installation.path("id").asLong(0) == installationId;
        }
        if (!theirs) {
            throw new ApiException(HttpStatus.FORBIDDEN, "You do not have access to that installation");
        }
        // Only repositories this user administers: being able to read one does not make it theirs.
        for (JsonNode repository : client.get(
                "/user/installations/" + installationId + "/repositories?per_page=100", userToken).path("repositories")) {
            if (!repository.path("permissions").path("admin").asBoolean(false)) {
                continue;
            }
            String name = repository.path("full_name").asString("");
            tenants.in(user.orgId(), () -> db.sql("""
                    insert into repositories (org_id, installation_id, full_name) values (?, ?, ?)
                    on conflict do nothing returning id""")
                    .params(user.orgId(), installationId, name)
                    .query(UUID.class).optional()
                    // Already ours: connecting again repeats a backfill that may have been lost.
                    .or(() -> db.sql("select id from repositories where lower(full_name) = lower(?)")
                            .param(name).query(UUID.class).optional()))
                    .ifPresent(id -> queue.send(new Job(Job.BACKFILL, user.orgId(), id)));
        }
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create("/#/settings")).build();
    }

    @DeleteMapping("/api/repositories/{id}")
    @PreAuthorize("hasRole('OWNER')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void disconnect(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        tenants.run(user.orgId(), () -> db.sql("delete from repositories where id = ?").param(id).update());
    }
}
