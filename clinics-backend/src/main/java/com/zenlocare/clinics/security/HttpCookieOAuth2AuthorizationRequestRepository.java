package com.zenlocare.clinics.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Keeps the in-flight OAuth2 authorization request (Directory SSO) in a signed cookie instead of the
 * HttpSession, so the Directory callback can land on any Clinics instance behind the load balancer.
 *
 * <p>Cookie {@value #COOKIE_NAME}: {@code HttpOnly; Secure; SameSite=Lax; Path=/}, five minutes. Value:
 * base64url(JSON) + "." + base64url(HMAC-SHA256(JSON)). The HMAC key is derived from {@code jwt.secret}
 * (HMAC-SHA256 keyed with "oauth2-auth-request" over the secret), never the raw secret. The payload is plain
 * JSON fields — never Java serialization — and the signature is checked, in constant time, before the JSON is
 * parsed. A cookie that is missing, tampered with, older than five minutes or for another {@code state} reads
 * as no request, and Spring then fails the login cleanly (back to /login?error=sso_failed).
 */
@Slf4j
@Component
public class HttpCookieOAuth2AuthorizationRequestRepository
        implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

    public static final String COOKIE_NAME = "oauth2_auth_request";
    static final Duration MAX_AGE = Duration.ofSeconds(300);
    /** An issuedAt further ahead than this came from a badly skewed clock. */
    private static final Duration FUTURE_SKEW = Duration.ofSeconds(60);
    private static final String KEY_LABEL = "oauth2-auth-request";
    private static final String HMAC = "HmacSHA256";

    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();

    private final ObjectMapper json = new ObjectMapper();
    private final byte[] key;
    private final Clock clock;

    @Autowired
    public HttpCookieOAuth2AuthorizationRequestRepository(@Value("${jwt.secret}") String jwtSecret) {
        this(jwtSecret, Clock.systemUTC());
    }

    HttpCookieOAuth2AuthorizationRequestRepository(String jwtSecret, Clock clock) {
        if (jwtSecret == null || jwtSecret.isBlank()) {
            throw new IllegalStateException("jwt.secret is required to sign the OAuth2 login cookie");
        }
        this.key = hmac(KEY_LABEL.getBytes(StandardCharsets.UTF_8), jwtSecret.getBytes(StandardCharsets.UTF_8));
        this.clock = clock;
    }

    /** Plain fields only; {@code attributes} carries {@code registration_id} (and PKCE/OIDC values). */
    record Payload(String authorizationUri, String clientId, String redirectUri, List<String> scopes, String state,
                   Map<String, Object> additionalParameters, Map<String, Object> attributes,
                   String authorizationRequestUri, long issuedAt) {
    }

    @Override
    public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
        String state = request.getParameter(OAuth2ParameterNames.STATE);
        if (state == null) {
            return null;
        }
        OAuth2AuthorizationRequest stored = readCookie(request);
        if (stored == null || stored.getState() == null || !MessageDigest.isEqual(
                state.getBytes(StandardCharsets.UTF_8), stored.getState().getBytes(StandardCharsets.UTF_8))) {
            return null;
        }
        return stored;
    }

    @Override
    public void saveAuthorizationRequest(OAuth2AuthorizationRequest authorizationRequest, HttpServletRequest request,
                                         HttpServletResponse response) {
        if (authorizationRequest == null) {
            clearCookie(response);
            return;
        }
        Payload payload = new Payload(
                authorizationRequest.getAuthorizationUri(),
                authorizationRequest.getClientId(),
                authorizationRequest.getRedirectUri(),
                List.copyOf(authorizationRequest.getScopes()),
                authorizationRequest.getState(),
                new LinkedHashMap<>(authorizationRequest.getAdditionalParameters()),
                new LinkedHashMap<>(authorizationRequest.getAttributes()),
                authorizationRequest.getAuthorizationRequestUri(),
                clock.instant().getEpochSecond());
        response.addHeader(HttpHeaders.SET_COOKIE, cookie(encode(payload), MAX_AGE).toString());
    }

    @Override
    public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request,
                                                                 HttpServletResponse response) {
        OAuth2AuthorizationRequest stored = loadAuthorizationRequest(request);
        if (cookieValue(request) != null) {
            clearCookie(response);
        }
        return stored;
    }

    // ── cookie ───────────────────────────────────────────────────────────────

    private static ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE_NAME, value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path("/")
                .maxAge(maxAge)
                .build();
    }

    private static void clearCookie(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString());
    }

    private static String cookieValue(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (COOKIE_NAME.equals(c.getName()) && c.getValue() != null && !c.getValue().isEmpty()) {
                return c.getValue();
            }
        }
        return null;
    }

    private OAuth2AuthorizationRequest readCookie(HttpServletRequest request) {
        String value = cookieValue(request);
        return value == null ? null : decode(value);
    }

    // ── signed value ─────────────────────────────────────────────────────────

    String encode(Payload payload) {
        try {
            byte[] body = json.writeValueAsBytes(payload);
            return B64.encodeToString(body) + "." + B64.encodeToString(hmac(key, body));
        } catch (Exception e) {
            throw new IllegalStateException("Could not write the OAuth2 login cookie", e);
        }
    }

    /** Null for anything not signed by us, unreadable, or outside the five-minute window. */
    OAuth2AuthorizationRequest decode(String value) {
        try {
            int dot = value.indexOf('.');
            if (dot <= 0 || dot != value.lastIndexOf('.')) {
                return null;
            }
            byte[] body = B64D.decode(value.substring(0, dot));
            byte[] signature = B64D.decode(value.substring(dot + 1));
            if (!MessageDigest.isEqual(hmac(key, body), signature)) {
                log.warn("OAuth2 login cookie rejected: bad signature");
                return null;
            }
            Payload p = json.readValue(body, Payload.class);
            Instant issued = Instant.ofEpochSecond(p.issuedAt());
            Instant now = clock.instant();
            if (issued.isBefore(now.minus(MAX_AGE)) || issued.isAfter(now.plus(FUTURE_SKEW))) {
                log.info("OAuth2 login cookie rejected: expired");
                return null;
            }
            return OAuth2AuthorizationRequest.authorizationCode()
                    .authorizationUri(p.authorizationUri())
                    .clientId(p.clientId())
                    .redirectUri(p.redirectUri())
                    .scopes(p.scopes() == null ? null : new LinkedHashSet<>(p.scopes()))
                    .state(p.state())
                    .additionalParameters(p.additionalParameters() == null ? Map.of() : p.additionalParameters())
                    .attributes(p.attributes() == null ? Map.of() : p.attributes())
                    .authorizationRequestUri(p.authorizationRequestUri())
                    .build();
        } catch (Exception e) {
            log.warn("OAuth2 login cookie rejected: {}", e.getMessage());
            return null;
        }
    }

    private static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(key, HMAC));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
