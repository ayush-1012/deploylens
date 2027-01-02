package com.deploylens.account;

import java.io.Serial;
import java.io.Serializable;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.UUID;

/** The signed-in user, stored in the server-side session. */
public record CurrentUser(UUID userId, UUID orgId, String email, String organisation, String role,
                          boolean emailVerified)
        implements Serializable, java.security.Principal {

    @Serial
    private static final long serialVersionUID = 1L;

    @JsonIgnore
    @Override
    public String getName() {
        return email;
    }

    @JsonIgnore
    public boolean isOwner() {
        return "OWNER".equals(role);
    }
}
