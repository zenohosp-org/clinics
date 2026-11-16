import './SignInScreen.css';

/**
 * The ZenoHosp sign-in screen. Every ZenoHosp app ships this same file (the
 * look is the HMS one), so moving from Directory into any app looks the same.
 * Change it in all apps together.
 *
 * Shown while a session is being set up or checked. With `error`, it says
 * what went wrong; `detail` replaces the "Redirecting to login..." line.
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
