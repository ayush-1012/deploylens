package com.deploylens.account;

import java.io.Serial;
import java.io.Serializable;
import java.util.UUID;

/** The signed-in user, stored in the server-side session. */
public record CurrentUser(UUID userId, UUID orgId, String email, String organisation, String role)
        implements Serializable, java.security.Principal {

    @Serial
    private static final long serialVersionUID = 1L;

    @Override
    public String getName() {
        return email;
    }

    public boolean isOwner() {
        return "OWNER".equals(role);
    }
}
