package com.deploylens.events;

import com.deploylens.account.CurrentUser;
import com.deploylens.core.ApiException;
import com.deploylens.core.Tenants;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

@RestController
@EnableMethodSecurity
class EventsApi {

    /** What a deployment or alerting tool posts. Send the same externalId again to update it. */
    record Event(@NotBlank @Pattern(regexp = "deployment|incident") String type,
                 @NotBlank @Size(max = 200) String externalId,
                 @NotBlank @Size(max = 200) String service,
                 @Size(max = 100) String environment,
                 @Size(max = 100) String status,
                 @NotBlank @Size(max = 500) String title,
                 @Size(max = 20_000) String description,
                 @Size(max = 2000) @Pattern(regexp = "https?://.*") String url,
                 @Size(max = 200) String version,
                 @NotNull Instant occurredAt,
                 Instant updatedAt) {}

    record NewKey(@NotBlank @Size(max = 100) String name) {}

    private final ApiKeys keys;
    private final EventInbox inbox;
    private final JsonMapper json;
    private final RecordStore records;
    private final Tenants tenants;

    EventsApi(ApiKeys keys, EventInbox inbox, JsonMapper json, RecordStore records, Tenants tenants) {
        this.keys = keys;
        this.inbox = inbox;
        this.json = json;
        this.records = records;
        this.tenants = tenants;
    }

    @PostMapping("/api/v1/events")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, String> receive(@RequestHeader(value = "Authorization", required = false) String authorization,
                                @Valid @RequestBody Event event) {
        UUID orgId = java.util.Optional.ofNullable(authorization)
                .filter(a -> a.startsWith("Bearer ")).flatMap(a -> keys.organisationFor(a.substring(7)))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Missing or invalid API key"));
        String delivery;
        String payload;
        if (event.updatedAt() == null) {
            // Without a timestamp every call is new, and its order is the order of arrival.
            var stamped = (tools.jackson.databind.node.ObjectNode) json.valueToTree(event);
            stamped.put("updatedAt", Instant.now().toString());
            payload = json.writeValueAsString(stamped);
            delivery = "api:" + UUID.randomUUID();
        } else {
            payload = json.writeValueAsString(event);
            delivery = "api:" + ApiKeys.sha256(payload);
        }
        inbox.accept(orgId, delivery, "api", payload);
        return Map.of("status", "accepted");
    }

    @GetMapping("/api/records")
    List<RecordStore.Stored> timeline(@AuthenticationPrincipal CurrentUser user,
                                      @RequestParam(required = false) String kind,
                                      @RequestParam(defaultValue = "100") int limit) {
        return tenants.in(user.orgId(), () -> records.latest(kind, limit));
    }

    @GetMapping("/api/keys")
    List<ApiKeys.Key> list(@AuthenticationPrincipal CurrentUser user) {
        return keys.list(user.orgId());
    }

    @PostMapping("/api/keys")
    @PreAuthorize("hasRole('OWNER')")
    @ResponseStatus(HttpStatus.CREATED)
    ApiKeys.Created create(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody NewKey body) {
        return keys.create(user.orgId(), body.name());
    }

    @DeleteMapping("/api/keys/{id}")
    @PreAuthorize("hasRole('OWNER')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        keys.revoke(user.orgId(), id);
    }
}
