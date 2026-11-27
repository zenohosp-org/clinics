package com.zenlocare.clinics.security;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Shared by every ZenoHosp backend (identical apart from the package line), like the class it tests.
 */
class HttpCookieOAuth2AuthorizationRequestRepositoryTest {

    /** SHA-256 of the canonical implementation with its package line removed. */
    private static final String CANONICAL_SHA256 = "862daf9f534fc188e25102731301a1d29a5ef71dabd5fa8ab575eea6f632e46b";

    private static final String SECRET = "test-secret-that-is-long-enough-for-hs256-0123456789";
    private static final Instant T0 = Instant.parse("2026-11-27T05:00:00Z");
    private static final String VERIFIER = "pkce-verifier-6f1c0b8e9d7a4c2b9e1f3a5d7c9b1e3f5a7c9d1b";

    private static HttpCookieOAuth2AuthorizationRequestRepository repo(Instant now) {
        return new HttpCookieOAuth2AuthorizationRequestRepository(SECRET, Clock.fixed(now, ZoneOffset.UTC));
    }

    private static OAuth2AuthorizationRequest request(String state) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put(OAuth2ParameterNames.REGISTRATION_ID, "directory");
        attributes.put("code_verifier", VERIFIER);
        Map<String, Object> additional = new LinkedHashMap<>();
        additional.put("code_challenge", "V73w9lgbLn3jZcPYl0_00hNxfxnkDt6Un_zamy8dPds");
        additional.put("code_challenge_method", "S256");
        return OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri("https://api-directory.zenohosp.com/oauth2/authorize")
                .clientId("some-client")
                .redirectUri("https://app.zenohosp.com/login/oauth2/code/directory")
                .scopes(Set.of("profile"))
                .state(state)
                .additionalParameters(additional)
                .attributes(attributes)
                .authorizationRequestUri("https://api-directory.zenohosp.com/oauth2/authorize?response_type=code&state=" + state)
                .build();
    }

    /** Saves with {@code writer}, then replays the cookie on a callback carrying {@code callbackState}. */
    private static MockHttpServletRequest callbackWithCookieFrom(HttpCookieOAuth2AuthorizationRequestRepository writer,
                                                                 OAuth2AuthorizationRequest saved, String callbackState) {
        MockHttpServletResponse res = new MockHttpServletResponse();
        writer.saveAuthorizationRequest(saved, new MockHttpServletRequest(), res);
        MockHttpServletRequest callback = new MockHttpServletRequest("GET", "/login/oauth2/code/directory");
        if (callbackState != null) {
            callback.setParameter(OAuth2ParameterNames.STATE, callbackState);
        }
        callback.setCookies(new Cookie(HttpCookieOAuth2AuthorizationRequestRepository.COOKIE_NAME, cookieValue(res)));
        return callback;
    }

    private static String setCookieHeader(MockHttpServletResponse res) {
        return res.getHeaders("Set-Cookie").stream()
                .filter(h -> h.startsWith(HttpCookieOAuth2AuthorizationRequestRepository.COOKIE_NAME + "="))
                .reduce((a, b) -> b).orElseThrow();
    }

    private static String cookieValue(MockHttpServletResponse res) {
        String h = setCookieHeader(res);
        return h.substring(h.indexOf('=') + 1, h.indexOf(';'));
    }

    @Test
    void roundTripOnAnotherInstanceWithTheSameSecret() {
        OAuth2AuthorizationRequest saved = request("state-1");
        MockHttpServletRequest callback = callbackWithCookieFrom(repo(T0), saved, "state-1");

        OAuth2AuthorizationRequest loaded = repo(T0.plusSeconds(30)).loadAuthorizationRequest(callback);

        assertThat(loaded).isNotNull();
        assertThat(loaded.getAuthorizationUri()).isEqualTo(saved.getAuthorizationUri());
        assertThat(loaded.getClientId()).isEqualTo(saved.getClientId());
        assertThat(loaded.getRedirectUri()).isEqualTo(saved.getRedirectUri());
        assertThat(loaded.getScopes()).isEqualTo(saved.getScopes());
        assertThat(loaded.getState()).isEqualTo("state-1");
        assertThat(loaded.getAdditionalParameters()).isEqualTo(saved.getAdditionalParameters());
        assertThat(loaded.getAttributes()).isEqualTo(saved.getAttributes());
        assertThat(loaded.getAuthorizationRequestUri()).isEqualTo(saved.getAuthorizationRequestUri());
    }

    @Test
    void cookieRevealsNothingReadable() {
        MockHttpServletResponse res = new MockHttpServletResponse();
        repo(T0).saveAuthorizationRequest(request("state-visible?"), new MockHttpServletRequest(), res);
        String value = cookieValue(res);

        assertThat(value).startsWith("v1.");
        String decoded = new String(java.util.Base64.getUrlDecoder().decode(value.substring(3)), StandardCharsets.ISO_8859_1);
        for (String secret : List.of(VERIFIER, "state-visible?", "some-client", "api-directory", "directory")) {
            assertThat(value).doesNotContain(secret);
            assertThat(decoded).doesNotContain(secret);
        }
    }

    @Test
    void eachSaveUsesAFreshNonce() {
        MockHttpServletResponse a = new MockHttpServletResponse();
        MockHttpServletResponse b = new MockHttpServletResponse();
        repo(T0).saveAuthorizationRequest(request("s"), new MockHttpServletRequest(), a);
        repo(T0).saveAuthorizationRequest(request("s"), new MockHttpServletRequest(), b);
        assertThat(cookieValue(a)).isNotEqualTo(cookieValue(b));
    }

    @Test
    void cookieAttributes() {
        MockHttpServletResponse res = new MockHttpServletResponse();
        repo(T0).saveAuthorizationRequest(request("s"), new MockHttpServletRequest(), res);
        String h = setCookieHeader(res);
        assertThat(h).contains("Path=/").contains("Max-Age=300").contains("Secure").contains("HttpOnly")
                .contains("SameSite=Lax").doesNotContainIgnoringCase("Domain=");
        assertThat(cookieValue(res).length()).isLessThan(HttpCookieOAuth2AuthorizationRequestRepository.MAX_COOKIE_VALUE_CHARS);
    }

    @Test
    void tamperedCookieIsIgnored() {
        MockHttpServletRequest callback = callbackWithCookieFrom(repo(T0), request("s"), "s");
        String v = callback.getCookies()[0].getValue();
        char last = v.charAt(v.length() - 5);
        String flipped = v.substring(0, v.length() - 5) + (last == 'A' ? 'B' : 'A') + v.substring(v.length() - 4);
        callback.setCookies(new Cookie(HttpCookieOAuth2AuthorizationRequestRepository.COOKIE_NAME, flipped));

        assertThat(repo(T0).loadAuthorizationRequest(callback)).isNull();
    }

    @Test
    void garbageAndOldFormatCookiesAreIgnored() {
        for (String junk : List.of("", "v1.", "v1.!!!", "v0.abc", "eyJhbGciOi.xyz", "v1.AAAA")) {
            MockHttpServletRequest callback = new MockHttpServletRequest();
            callback.setParameter(OAuth2ParameterNames.STATE, "s");
            callback.setCookies(new Cookie(HttpCookieOAuth2AuthorizationRequestRepository.COOKIE_NAME, junk));
            assertThat(repo(T0).loadAuthorizationRequest(callback)).as(junk).isNull();
        }
    }

    @Test
    void anotherSecretCannotReadIt() {
        MockHttpServletRequest callback = callbackWithCookieFrom(repo(T0), request("s"), "s");
        var other = new HttpCookieOAuth2AuthorizationRequestRepository(SECRET + "-other", Clock.fixed(T0, ZoneOffset.UTC));
        assertThat(other.loadAuthorizationRequest(callback)).isNull();
    }

    @Test
    void expiresAfterFiveMinutes() {
        MockHttpServletRequest callback = callbackWithCookieFrom(repo(T0), request("s"), "s");
        assertThat(repo(T0.plusSeconds(300)).loadAuthorizationRequest(callback)).isNotNull();
        assertThat(repo(T0.plusSeconds(301)).loadAuthorizationRequest(callback)).isNull();
    }

    @Test
    void cookieFromTheFutureIsIgnored() {
        MockHttpServletRequest callback = callbackWithCookieFrom(repo(T0.plusSeconds(120)), request("s"), "s");
        assertThat(repo(T0).loadAuthorizationRequest(callback)).isNull();
    }

    @Test
    void stateMustMatchTheCallback() {
        assertThat(repo(T0).loadAuthorizationRequest(callbackWithCookieFrom(repo(T0), request("s1"), "s2"))).isNull();
        assertThat(repo(T0).loadAuthorizationRequest(callbackWithCookieFrom(repo(T0), request("s1"), null))).isNull();
    }

    @Test
    void missingCookieMeansNoLoginInProgress() {
        MockHttpServletRequest callback = new MockHttpServletRequest();
        callback.setParameter(OAuth2ParameterNames.STATE, "s");
        assertThat(repo(T0).loadAuthorizationRequest(callback)).isNull();
    }

    @Test
    void removeReturnsTheRequestAndClearsTheCookie() {
        MockHttpServletRequest callback = callbackWithCookieFrom(repo(T0), request("s"), "s");
        MockHttpServletResponse res = new MockHttpServletResponse();

        assertThat(repo(T0).removeAuthorizationRequest(callback, res)).isNotNull();
        assertThat(setCookieHeader(res)).startsWith(HttpCookieOAuth2AuthorizationRequestRepository.COOKIE_NAME + "=;")
                .contains("Max-Age=0").contains("Path=/");
    }

    @Test
    void removeClearsTheCookieEvenWhenItIsInvalid() {
        MockHttpServletRequest callback = callbackWithCookieFrom(repo(T0), request("s"), "other");
        MockHttpServletResponse res = new MockHttpServletResponse();
        assertThat(repo(T0).removeAuthorizationRequest(callback, res)).isNull();
        assertThat(setCookieHeader(res)).contains("Max-Age=0");
    }

    @Test
    void savingNullClearsTheCookie() {
        MockHttpServletResponse res = new MockHttpServletResponse();
        repo(T0).saveAuthorizationRequest(null, new MockHttpServletRequest(), res);
        assertThat(setCookieHeader(res)).contains("Max-Age=0");
    }

    @Test
    void nonTextValuesAreRefusedLoudly() {
        Map<String, Object> attributes = new LinkedHashMap<>(request("s").getAttributes());
        attributes.put("unexpected", 42);
        OAuth2AuthorizationRequest odd = OAuth2AuthorizationRequest.from(request("s")).attributes(attributes).build();
        assertThatThrownBy(() -> repo(T0).saveAuthorizationRequest(odd, new MockHttpServletRequest(), new MockHttpServletResponse()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void blankSecretIsRefused() {
        assertThatThrownBy(() -> new HttpCookieOAuth2AuthorizationRequestRepository(" "))
                .isInstanceOf(IllegalStateException.class);
    }

    /** The same file is in every backend; a copy that drifts must be changed everywhere, on purpose. */
    @Test
    void implementationMatchesTheCanonicalCopy() throws Exception {
        Path source = Path.of("src/main/java",
                HttpCookieOAuth2AuthorizationRequestRepository.class.getPackageName().replace('.', '/'),
                "HttpCookieOAuth2AuthorizationRequestRepository.java");
        String body = Files.readAllLines(source, StandardCharsets.UTF_8).stream()
                .filter(line -> !line.startsWith("package "))
                .collect(Collectors.joining("\n"));
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8)));
        assertThat(sha).as("HttpCookieOAuth2AuthorizationRequestRepository differs from the canonical copy "
                + "in ~/.zenohosp/shared/oauth2-cookie/ — change every app together").isEqualTo(CANONICAL_SHA256);
    }
}
