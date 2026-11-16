import { useEffect, useState } from 'react';
import './SignInScreen.css';

// A session check on refresh usually answers well within this; showing
// nothing until then avoids a flash of a loader on every reload.
const SESSION_CHECK_DELAY_MS = 400;

/**
 * The ZenoHosp sign-in screen. Every ZenoHosp app ships this same file (the
 * look is the HMS one), so moving from Directory into any app looks the same.
 * Change it in all apps together.
 *
 * Shown only while a sign-in is being completed (the SSO callback). With
 * `error`, it says what went wrong; `detail` replaces the
 * "Redirecting to login..." line. For the session check on a refresh, use
 * SessionCheck instead.
 */
export default function SignInScreen({ error, detail }) {
    if (error) {
        return (
            <div className="zh-signin" role="alert">
                <div className="zh-signin__card">
                    <div className="zh-signin__error-icon" aria-hidden="true">
                        <svg width="20" height="20" fill="none" viewBox="0 0 24 24" stroke="currentColor">
                            <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M6 18L18 6M6 6l12 12" />
                        </svg>
                    </div>
                    <p className="zh-signin__title is-danger">{error}</p>
                    <p className="zh-signin__desc">{detail ?? 'Redirecting to login...'}</p>
                </div>
            </div>
        );
    }

    return (
        <div className="zh-signin" role="status" aria-live="polite">
            <div className="zh-signin__card">
                <div className="zh-signin__spinner" aria-hidden="true" />
                <p className="zh-signin__title">Completing sign-in...</p>
                <p className="zh-signin__desc">Please wait while we set up your session.</p>
            </div>
        </div>
    );
}

/**
 * Shown while an already signed-in session is checked (every page refresh).
 * Shows nothing at first, then only a spinner if the check takes a while, so
 * a refresh never says "Completing sign-in...".
 */
export function SessionCheck() {
    const [slow, setSlow] = useState(false);

    useEffect(() => {
        const t = setTimeout(() => setSlow(true), SESSION_CHECK_DELAY_MS);
        return () => clearTimeout(t);
    }, []);

    return (
        <div className="zh-signin is-quiet" role="status" aria-busy="true" aria-label="Loading">
            {slow && <div className="zh-signin__spinner" aria-hidden="true" />}
        </div>
    );
}
