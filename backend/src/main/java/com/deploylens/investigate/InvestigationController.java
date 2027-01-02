package com.deploylens.investigate;

import com.deploylens.account.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class InvestigationController {

    record Ask(@NotBlank @Size(max = 1000) String question, UUID incidentId) {}

    private final InvestigationService investigations;

    InvestigationController(InvestigationService investigations) {
        this.investigations = investigations;
    }

    @PostMapping("/api/investigations")
    InvestigationService.Investigation investigate(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody Ask ask) {
        return investigations.investigate(user.orgId(), ask.question().strip(), ask.incidentId());
    }

    @GetMapping("/api/investigations")
    List<InvestigationService.Investigation> recent(@AuthenticationPrincipal CurrentUser user) {
        return investigations.recent(user.orgId());
    }
}
