package com.deploylens.github;

import com.deploylens.core.Tenants;
import com.deploylens.events.EventMapper;
import com.deploylens.events.TimelineRecord;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Turns GitHub webhook and REST payloads into timeline records. The service is the repository name. */
@Component
class GitHubMapper implements EventMapper {

    private static final Logger log = LoggerFactory.getLogger(GitHubMapper.class);
    private static final int MAX_DIFF = 8_000;
    private static final int MAX_DIFFS_PER_PUSH = 20;

    private final GitHubClient client;
    private final GitHubProperties github;
    private final Tenants tenants;
    private final JdbcClient db;

    GitHubMapper(GitHubClient client, GitHubProperties github, Tenants tenants, JdbcClient db) {
        this.client = client;
        this.github = github;
        this.tenants = tenants;
        this.db = db;
    }

    @Override
    public boolean supports(String type) {
        return type.startsWith("github:");
    }

    @Override
    public List<TimelineRecord> map(UUID orgId, String type, JsonNode payload) {
        JsonNode repository = payload.path("repository");
        String service = repository.path("name").asString("");
        String fullName = repository.path("full_name").asString("");
        return switch (type) {
            case "github:push" -> push(orgId, payload, service, fullName);
            case "github:pull_request" -> List.of(pullRequest(payload.path("pull_request"), service, fullName));
            case "github:workflow_run" -> List.of(workflowRun(payload.path("workflow_run"), service));
            case "github:deployment_status" -> List.of(deployment(payload, service));
            default -> List.of();
        };
    }

    private List<TimelineRecord> push(UUID orgId, JsonNode payload, String service, String fullName) {
        String branch = payload.path("ref").asString("").replaceFirst("^refs/heads/", "");
        Optional<String> token = token(orgId, fullName);
        List<TimelineRecord> records = new ArrayList<>();
        for (JsonNode commit : payload.path("commits")) {
            String sha = commit.path("id").asString("");
            String message = commit.path("message").asString("");
            StringBuilder body = new StringBuilder(message);
            for (String list : List.of("added", "modified", "removed")) {
                for (JsonNode file : commit.path(list)) {
                    body.append('\n').append(list).append(": ").append(file.asString(""));
                }
            }
            if (records.size() < MAX_DIFFS_PER_PUSH) {
                token.ifPresent(t -> body.append(diff(fullName, sha, t)));
            }
            Instant at = time(commit.path("timestamp"));
            records.add(new TimelineRecord("commit", "github", sha, service, null, null, firstLine(message),
                    body.toString(), commit.path("url").asString(""), branch, at, at));
        }
        return records;
    }

    /** A commit as returned by the REST API, used when backfilling. */
    TimelineRecord commit(JsonNode commit, String service, String fullName, String token) {
        String sha = commit.path("sha").asString("");
        String message = commit.path("commit").path("message").asString("");
        Instant at = time(commit.path("commit").path("committer").path("date"));
        return new TimelineRecord("commit", "github", sha, service, null, null, firstLine(message),
                message + diff(fullName, sha, token), commit.path("html_url").asString(""), null, at, at);
    }

    TimelineRecord pullRequest(JsonNode pr, String service, String fullName) {
        boolean merged = !pr.path("merged_at").asString("").isEmpty();
        String title = pr.path("title").asString("");
        return new TimelineRecord("pull_request", "github", fullName + "#" + pr.path("number").asLong(0), service, null,
                merged ? "merged" : pr.path("state").asString(""), title,
                title + "\n" + pr.path("body").asString(""), pr.path("html_url").asString(""),
                pr.path("head").path("ref").asString(""),
                time(merged ? pr.path("merged_at") : pr.path("created_at")), time(pr.path("updated_at")));
    }

    TimelineRecord workflowRun(JsonNode run, String service) {
        String conclusion = run.path("conclusion").asString("");
        String status = conclusion.isEmpty() ? run.path("status").asString("") : conclusion;
        String title = run.path("name").asString("") + ": " + run.path("display_title").asString("");
        return new TimelineRecord("workflow_run", "github", Long.toString(run.path("id").asLong(0)), service, null,
                status, title, title + "\nbranch " + run.path("head_branch").asString("") + " " + status,
                run.path("html_url").asString(""), run.path("head_sha").asString(""),
                time(run.path("created_at")), time(run.path("updated_at")));
    }

    private TimelineRecord deployment(JsonNode payload, String service) {
        JsonNode deployment = payload.path("deployment");
        JsonNode status = payload.path("deployment_status");
        String sha = deployment.path("sha").asString("");
        String environment = deployment.path("environment").asString("");
        String state = status.path("state").asString("");
        return new TimelineRecord("deployment", "github", Long.toString(deployment.path("id").asLong(0)), service,
                environment, state, "Deploy " + service + " to " + environment + " (" + state + ")",
                deployment.path("description").asString("") + "\ncommit " + sha,
                status.path("log_url").asString(""), sha,
                time(deployment.path("created_at")), time(status.path("created_at")));
    }

    private Optional<String> token(UUID orgId, String fullName) {
        if (!github.configured()) {
            return Optional.empty();
        }
        var installation = tenants.in(orgId, () -> db.sql(
                "select installation_id from repositories where lower(full_name) = lower(?)")
                .param(fullName).query(Long.class).optional());
        try {
            return installation.map(client::installationToken);
        } catch (IllegalStateException e) {
            log.warn("No diffs for {}: {}", fullName, e.getMessage());
            return Optional.empty(); // the commits are in the payload and are still recorded
        }
    }

    private String diff(String fullName, String sha, String token) {
        try {
            StringBuilder diff = new StringBuilder();
            for (JsonNode file : client.get("/repos/" + fullName + "/commits/" + sha, token).path("files")) {
                diff.append("\n--- ").append(file.path("filename").asString("")).append('\n')
                        .append(file.path("patch").asString(""));
                if (diff.length() >= MAX_DIFF) {
                    return diff.substring(0, MAX_DIFF);
                }
            }
            return diff.toString();
        } catch (IllegalStateException e) {
            // The commit is still worth recording without its diff.
            log.warn("No diff for {}@{}: {}", fullName, sha, e.getMessage());
            return "";
        }
    }

    private static String firstLine(String message) {
        return message.lines().findFirst().orElse("(no message)");
    }

    private static Instant time(JsonNode node) {
        String value = node.asString("");
        return value.isEmpty() ? Instant.now() : OffsetDateTime.parse(value).toInstant();
    }
}
