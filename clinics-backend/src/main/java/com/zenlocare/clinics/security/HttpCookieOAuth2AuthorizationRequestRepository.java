package com.zenlocare.clinics.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Keeps an in-flight OAuth2 login (state, PKCE code_verifier, redirect URI) in an encrypted cookie
 * instead of the HttpSession, so the Directory callback can land on any instance of this app.
 *
 * <p>The cookie is AES-256-GCM encrypted and authenticated: the browser can neither read it (the PKCE
 * verifier stays secret) nor change it. The key is derived from {@code jwt.secret}, which every
 * instance already shares. The cookie is HttpOnly, Secure, SameSite=Lax, host-only, lives five
 * minutes and is cleared as soon as the callback reads it. Anything that does not decrypt, is too
 * old, or whose state does not match the callback is treated as "no login in progress", so Spring
 * fails that login cleanly and the user simply signs in again.
 *
 * <p>ONE implementation for every ZenoHosp backend: this file is byte-for-byte identical in each app
 * apart from the package line, and {@code HttpCookieOAuth2AuthorizationRequestRepositoryTest}
 * fails if a copy drifts. Change it everywhere at once (canonical copy:
 * ~/.zenohosp/shared/oauth2-cookie/).
 */
public final class HttpCookieOAuth2AuthorizationRequestRepository
        implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

    public static final String COOKIE_NAME = "oauth2_auth_request";
    static final Duration MAX_AGE = Duration.ofMinutes(5);
    static final Duration FUTURE_SKEW = Duration.ofMinutes(1);
    /** Browsers drop cookies above ~4 KB; refuse loudly instead of losing the login silently. */
    static final int MAX_COOKIE_VALUE_CHARS = 3800;

    private static final Logger log = LoggerFactory.getLogger(HttpCookieOAuth2AuthorizationRequestRepository.class);
    private static final String VERSION = "v1";
    private static final byte FORMAT = 1;
    private static final byte[] KEY_LABEL = "zenohosp/oauth2-auth-request/v1".getBytes(StandardCharsets.UTF_8);
    private static final byte[] AAD = (COOKIE_NAME + "/" + VERSION).getBytes(StandardCharsets.UTF_8);
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;
    private final Clock clock;

    public HttpCookieOAuth2AuthorizationRequestRepository(String jwtSecret) {
        this(jwtSecret, Clock.systemUTC());
    }

    HttpCookieOAuth2AuthorizationRequestRepository(String jwtSecret, Clock clock) {
        if (jwtSecret == null || jwtSecret.isBlank()) {
            throw new IllegalStateException("jwt.secret is required to encrypt the OAuth2 login cookie");
        }
        this.key = new SecretKeySpec(hmacSha256(KEY_LABEL, jwtSecret.getBytes(StandardCharsets.UTF_8)), "AES");
        this.clock = clock;
    }

    @Override
    public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
        String state = request.getParameter(OAuth2ParameterNames.STATE);
        if (state == null) {
            return null;
        }
        OAuth2AuthorizationRequest stored = read(request);
        if (stored == null || stored.getState() == null) {
            return null;
        }
        boolean sameState = MessageDigest.isEqual(
                state.getBytes(StandardCharsets.UTF_8), stored.getState().getBytes(StandardCharsets.UTF_8));
        if (!sameState) {
            log.info("OAuth2 callback state does not match the login cookie (another sign-in started since?)");
            return null;
        }
        return stored;
    }

    @Override
    public void saveAuthorizationRequest(OAuth2AuthorizationRequest authorizationRequest,
                                         HttpServletRequest request, HttpServletResponse response) {
        if (authorizationRequest == null) {
            clear(response);
            return;
        }
        String value = encode(authorizationRequest);
        if (value.length() > MAX_COOKIE_VALUE_CHARS) {
            throw new IllegalStateException("OAuth2 login cookie too large: " + value.length() + " chars");
        }
        response.addHeader(HttpHeaders.SET_COOKIE, cookie(value, MAX_AGE).toString());
    }

    @Override
    public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request,
                                                                 HttpServletResponse response) {
        OAuth2AuthorizationRequest stored = loadAuthorizationRequest(request);
        clear(response);
        return stored;
    }

    private static void clear(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString());
    }

    private static ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE_NAME, value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path("/")
                .maxAge(maxAge)
                .build();
    }

    private OAuth2AuthorizationRequest read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (COOKIE_NAME.equals(c.getName())) {
                return decode(c.getValue());
            }
        }
        return null;
    }

    String encode(OAuth2AuthorizationRequest r) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(512);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeByte(FORMAT);
            out.writeLong(clock.instant().getEpochSecond());
            writeText(out, r.getAuthorizationUri());
            writeText(out, r.getClientId());
            writeText(out, r.getRedirectUri());
            List<String> scopes = new ArrayList<>(r.getScopes());
            out.writeInt(scopes.size());
            for (String s : scopes) {
                writeText(out, s);
            }
            writeText(out, r.getState());
            writeTextMap(out, r.getAdditionalParameters());
            writeTextMap(out, r.getAttributes());
            writeText(out, r.getAuthorizationRequestUri());
            out.flush();

            byte[] nonce = new byte[NONCE_BYTES];
            RANDOM.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(AAD);
            byte[] sealed = cipher.doFinal(bytes.toByteArray());

            byte[] blob = new byte[nonce.length + sealed.length];
            System.arraycopy(nonce, 0, blob, 0, nonce.length);
            System.arraycopy(sealed, 0, blob, nonce.length, sealed.length);
            return VERSION + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(blob);
        } catch (IOException | GeneralSecurityException e) {
            throw new IllegalStateException("Could not write the OAuth2 login cookie", e);
        }
    }

    OAuth2AuthorizationRequest decode(String value) {
        if (value == null || !value.startsWith(VERSION + ".")) {
            return null;
        }
        try {
            byte[] blob = Base64.getUrlDecoder().decode(value.substring(VERSION.length() + 1));
            if (blob.length < NONCE_BYTES + TAG_BITS / 8) {
                return null;
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, blob, 0, NONCE_BYTES));
            cipher.updateAAD(AAD);
            byte[] plain = cipher.doFinal(blob, NONCE_BYTES, blob.length - NONCE_BYTES);

            DataInputStream in = new DataInputStream(new ByteArrayInputStream(plain));
            if (in.readByte() != FORMAT) {
                return null;
            }
            long issuedAt = in.readLong();
            long now = clock.instant().getEpochSecond();
            if (now - issuedAt > MAX_AGE.toSeconds() || issuedAt - now > FUTURE_SKEW.toSeconds()) {
                log.info("OAuth2 login cookie expired; the user has to start signing in again");
                return null;
            }
            String authorizationUri = readText(in);
            String clientId = readText(in);
            String redirectUri = readText(in);
            int scopeCount = in.readInt();
            if (scopeCount < 0 || scopeCount > 64) {
                return null;
            }
            LinkedHashSet<String> scopes = new LinkedHashSet<>();
            for (int i = 0; i < scopeCount; i++) {
                scopes.add(readText(in));
            }
            String state = readText(in);
            Map<String, Object> additionalParameters = readTextMap(in);
            Map<String, Object> attributes = readTextMap(in);
            String authorizationRequestUri = readText(in);
            if (in.available() != 0 || authorizationUri == null || clientId == null
                    || attributes.get(OAuth2ParameterNames.REGISTRATION_ID) == null) {
                return null;
            }
            return OAuth2AuthorizationRequest.authorizationCode()
                    .authorizationUri(authorizationUri)
                    .clientId(clientId)
                    .redirectUri(redirectUri)
                    .scopes(scopes)
                    .state(state)
                    .additionalParameters(additionalParameters)
                    .attributes(attributes)
                    .authorizationRequestUri(authorizationRequestUri)
                    .build();
        } catch (AEADBadTagException e) {
            log.info("OAuth2 login cookie did not decrypt (tampered, or written with another key)");
            return null;
        } catch (IOException | GeneralSecurityException | IllegalArgumentException e) {
            log.info("Ignoring unreadable OAuth2 login cookie: {}", e.toString());
            return null;
        }
    }

    private static void writeText(DataOutputStream out, String s) throws IOException {
        out.writeBoolean(s != null);
        if (s != null) {
            out.writeUTF(s);
        }
    }

    private static String readText(DataInputStream in) throws IOException {
        return in.readBoolean() ? in.readUTF() : null;
    }

    private static void writeTextMap(DataOutputStream out, Map<String, Object> map) throws IOException {
        Map<String, Object> m = map == null ? Map.of() : map;
        out.writeInt(m.size());
        for (Map.Entry<String, Object> e : m.entrySet()) {
            if (!(e.getValue() instanceof String) && e.getValue() != null) {
                throw new IllegalStateException("OAuth2 login value is not text: " + e.getKey());
            }
            writeText(out, e.getKey());
            writeText(out, (String) e.getValue());
        }
    }

    private static Map<String, Object> readTextMap(DataInputStream in) throws IOException {
        int size = in.readInt();
        if (size < 0 || size > 64) {
            throw new IOException("bad map size " + size);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < size; i++) {
            m.put(readText(in), readText(in));
        }
        return m;
    }

    private static byte[] hmacSha256(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
