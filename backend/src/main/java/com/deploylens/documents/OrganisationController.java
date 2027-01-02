package com.deploylens.documents;

import com.deploylens.account.AccountService;
import com.deploylens.account.CurrentUser;
import com.deploylens.core.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class OrganisationController {

    record Confirm(@NotBlank String password) {}

    private final AccountService accounts;
    private final DocumentService documents;

    OrganisationController(AccountService accounts, DocumentService documents) {
        this.accounts = accounts;
        this.documents = documents;
    }

    /** Irreversible, so the password is asked for again. */
    @DeleteMapping("/api/organisation")
    @PreAuthorize("hasRole('OWNER')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal CurrentUser user, @Valid @RequestBody Confirm confirm,
                HttpServletRequest request) {
        if (!accounts.passwordMatches(user.userId(), confirm.password())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Wrong password");
        }
        documents.deleteAll(user.orgId()); // files first: if this fails, deleting can be retried
        accounts.deleteOrganisation(user.orgId());
        request.getSession().invalidate();
    }
}
