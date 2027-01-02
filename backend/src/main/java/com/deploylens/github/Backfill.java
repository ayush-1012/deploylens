package com.deploylens.github;

import com.deploylens.core.Tenants;
import com.deploylens.events.RecordListener;
import com.deploylens.events.RecordStore;
import com.deploylens.events.TimelineRecord;
import com.deploylens.jobs.Job;
import com.deploylens.jobs.JobHandler;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Imports recent history once, when a repository is connected. A retry writes the same records again. */
@Component
class Backfill implements JobHandler {

    private static final int RECENT = 30;

    private record Target(long installationId, String fullName) {}

    private final Tenants tenants;
    private final JdbcClient db;
    private final GitHubClient client;
    private final GitHubMapper mapper;
    private final RecordStore records;
    private final List<RecordListener> listeners;

    Backfill(Tenants tenants, JdbcClient db, GitHubClient client, GitHubMapper mapper, RecordStore records,
             List<RecordListener> listeners) {
        this.tenants = tenants;
        this.db = db;
        this.client = client;
        this.mapper = mapper;
        this.records = records;
        this.listeners = listeners;
    }

    @Override
    public String type() {
        return Job.BACKFILL;
    }

    @Override
    public void handle(Job job) {
        Optional<Target> found = tenants.in(job.orgId(), () -> db.sql(
                "select installation_id, full_name from repositories where id = ?")
                .param(job.id()).query(Target.class).optional());
        if (found.isEmpty()) {
            return;
        }
        Target target = found.get();
        String repository = "/repos/" + target.fullName();
        String service = target.fullName().substring(target.fullName().indexOf('/') + 1);
        String token = client.installationToken(target.installationId());

        List<TimelineRecord> found30 = new ArrayList<>();
        for (JsonNode commit : client.get(repository + "/commits?per_page=" + RECENT, token)) {
            found30.add(mapper.commit(commit, service, target.fullName(), token));
        }
        for (JsonNode pr : client.get(repository + "/pulls?state=all&sort=updated&direction=desc&per_page=" + RECENT, token)) {
            found30.add(mapper.pullRequest(pr, service, target.fullName()));
        }
        for (JsonNode run : client.get(repository + "/actions/runs?per_page=" + RECENT, token).path("workflow_runs")) {
            found30.add(mapper.workflowRun(run, service));
        }
        List<UUID> changed = tenants.in(job.orgId(), () -> found30.stream()
                .map(r -> records.upsert(job.orgId(), r)).flatMap(Optional::stream).toList());
        changed.forEach(id -> listeners.forEach(l -> l.changed(job.orgId(), id)));
    }
}
