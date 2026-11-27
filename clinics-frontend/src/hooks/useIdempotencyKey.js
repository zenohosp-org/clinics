import { useCallback, useRef } from 'react';

/**
 * One idempotency key per ATTEMPT of a money/stock action, kept until that action succeeds.
 *
 *   const { key, succeeded } = useIdempotencyKey();
 *   await api.collectPayment(id, body, { headers: { 'Idempotency-Key': key() } });
 *   succeeded();                       // next click is a new action → new key
 *
 * `key()` returns the same value until `succeeded()` is called, so a retry after a timeout or a 502
 * replays the SAME key and the backend returns the row that already won instead of writing twice.
 * Never generate the key inside the API call: that defeats the purpose.
 *
 * ONE implementation for every ZenoHosp frontend (canonical copy: ~/.zenohosp/shared/idempotency/).
 */
export function newIdempotencyKey() {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') return crypto.randomUUID();
  const bytes = new Uint8Array(16);
  (crypto || window.crypto).getRandomValues(bytes);
  return Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
}

export default function useIdempotencyKey() {
  const ref = useRef(null);
  const key = useCallback(() => {
    if (!ref.current) ref.current = newIdempotencyKey();
    return ref.current;
  }, []);
  const succeeded = useCallback(() => {
    ref.current = null;
  }, []);
  return { key, succeeded };
}
