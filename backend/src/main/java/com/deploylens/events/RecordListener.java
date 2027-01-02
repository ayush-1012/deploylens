package com.deploylens.events;

import java.util.UUID;

/** Told when a record was created or changed, after it is committed. */
public interface RecordListener {

    void changed(UUID orgId, UUID recordId);
}
