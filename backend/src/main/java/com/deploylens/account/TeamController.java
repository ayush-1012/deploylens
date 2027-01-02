package com.deploylens.account;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class TeamController {

    private static final String ROLES = "OWNER|MEMBER";

    record NewInvite(@NotBlank @Email @Size(max = 254) String email, @NotBlank @Pattern(regexp = ROLES) String role) {}

    record Role(@NotBlank @Pattern(regexp = ROLES) String role) {}

    record Accept(@NotBlank @Size(max = 100) String token, @NotBlank @Size(min = 10, max = 72) String password) {}

    private final Team team;
    private final AuthController auth;

    TeamController(Team team, AuthController auth) {
        this.team = team;
        this.auth = auth;
    }

    @GetMapping("/api/team")
    Map<String, Object> list(@AuthenticationPrincipal CurrentUser user) {
        return Map.of("members", team.members(user.orgId()),
                "invites", user.isOwner() ? team.invites(user.orgId()) : java.util.List.of());
    }

    @PostMapping("/api/team/invites")
    @PreAuthorize("hasRole('OWNER')")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void invite(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody NewInvite body) {
        team.invite(user, body.email(), body.role());
    }

    @DeleteMapping("/api/team/invites/{id}")
    @PreAuthorize("hasRole('OWNER')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void withdraw(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        team.withdraw(user.orgId(), id);
    }

    @PutMapping("/api/team/members/{id}")
    @PreAuthorize("hasRole('OWNER')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void role(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id, @Valid @RequestBody Role body) {
        team.changeRole(user.orgId(), id, body.role());
    }

    @DeleteMapping("/api/team/members/{id}")
    @PreAuthorize("hasRole('OWNER')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@AuthenticationPrincipal CurrentUser user, @PathVariable UUID id) {
        team.remove(user.orgId(), id);
    }

    @PostMapping("/api/auth/invite")
    CurrentUser accept(@Valid @RequestBody Accept body, HttpServletRequest request, HttpServletResponse response) {
        return auth.startSession(team.accept(body.token(), body.password()), request, response);
    }
}
