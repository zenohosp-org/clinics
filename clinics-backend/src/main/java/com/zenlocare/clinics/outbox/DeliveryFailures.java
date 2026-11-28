package com.zenlocare.clinics.outbox;

/**
 * Decides whether an outbox delivery that failed should keep retrying or be parked for a person.
 *
 * <p>Two kinds of failure must never park a row as FAILED, because nothing is wrong with the posting itself and
 * it goes through on its own once the cause passes: the peer being unreachable or briefly refusing (I/O error,
 * timeout, HTTP 5xx, 401/403 while a service token rotates, 408, 429), and the hospital not having finished its
 * setup yet ({@link AwaitingSetup}, e.g. no default Finance account for a GSTIN). Parking those left real sales
 * out of the books with nobody retrying them. Every outbox posting carries a deterministic idempotency key, so
 * retrying until it lands can never post twice. Anything else (the peer refusing the posting) is permanent and
 * is parked after the attempt cap, where the stuck-postings view lists it.
 *
 * <p>ONE implementation for every ZenoHosp backend with an outbox (canonical copy: ~/.zenohosp/shared/delivery-failures/).
 */
public final class DeliveryFailures {

    /** Longest wait between tries of a delivery that never gives up. */
    public static final long RETRY_FOREVER_MAX_WAIT_MINUTES = 60;

    private DeliveryFailures() {
    }

    /** Thrown by a delivery that cannot happen until the hospital completes its setup; never parks the row. */
    public static class AwaitingSetup extends RuntimeException {
        public AwaitingSetup(String message) {
            super(message);
        }
    }

    /** True when the row should keep being retried, whatever its attempt count. */
    public static boolean retryForever(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof AwaitingSetup) {
                return true;
            }
            if (t instanceof org.springframework.web.client.ResourceAccessException || t instanceof java.io.IOException) {
                return true;
            }
            if (t instanceof org.springframework.web.client.RestClientResponseException r) {
                int code = r.getStatusCode().value();
                return code >= 500 || code == 401 || code == 403 || code == 408 || code == 429;
            }
        }
        return false;
    }
}
