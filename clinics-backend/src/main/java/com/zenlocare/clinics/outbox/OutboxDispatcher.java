package com.zenlocare.clinics.outbox;

/** Delivers one kind of outbox row to its peer app. Throw on failure; the service records and retries. */
public interface OutboxDispatcher {

    String kind();

    /**
     * @param bearerToken the caller's token when delivering right after commit, null from the retry job
     *                    (the dispatcher then mints a service token for the row's hospital)
     */
    void deliver(OutboxService.OutboxRow row, String bearerToken);
}
