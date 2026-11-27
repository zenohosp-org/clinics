package com.zenlocare.clinics.security;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The OAuth2 login state lives in a signed cookie, so the Directory callback works on any instance. */
class HttpCookieOAuth2AuthorizationRequestRepositoryTest {

    private static final String SECRET = "test-secret-test-secret-test-secret-test-secret";
    private static final Instant T0 = Instant.parse("2026-11-27T10:00:00Z");

    private final HttpCookieOAuth2AuthorizationRequestRepository repo = at(T0);

    private static HttpCookieOAuth2AuthorizationRequestRepository at(Instant now) {
        return new HttpCookieOAuth2AuthorizationRequestRepository(SECRET, Clock.fixed(now, ZoneOffset.UTC));
    }

    private static OAuth2AuthorizationRequest request() {
        return OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri("https://directory.zenohosp.com/oauth2/authorize")
                .clientId("clinics")
                .redirectUri("https://clinics.zenohosp.com/login/oauth2/code/directory")
                .scopes(Set.of("openid", "profile", "email"))
                .state("state-123")
                .additionalParameters(Map.of("nonce", "n-hash"))
                .attributes(Map.of(OAuth2ParameterNames.REGISTRATION_ID, "directory", "nonce", "n-raw"))
                .build();
    }

    /** Saves with {@code writer}, returns the Set-Cookie header. */
    private static String save(HttpCookieOAuth2AuthorizationRequestRepository writer, OAuth2AuthorizationRequest r) {
        MockHttpServletResponse response = new MockHttpServletResponse();
        writer.saveAuthorizationRequest(r, new MockHttpServletRequest(), response);
        return response.getHeader("Set-Cookie");
    }

    private static String valueOf(String setCookie) {
        return setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'));
    }

    private static MockHttpServletRequest callback(String cookieValue, String state) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/login/oauth2/code/directory");
        if (state != null) request.setParameter(OAuth2ParameterNames.STATE, state);
        if (cookieValue != null) request.setCookies(new Cookie(HttpCookieOAuth2AuthorizationRequestRepository.COOKIE_NAME, cookieValue));
        return request;
    }

    @Test
    void roundTripKeepsEveryField() {
        OAuth2AuthorizationRequest original = request();
        String header = save(repo, original);

        assertTrue(header.startsWith("oauth2_auth_request="));
        assertTrue(header.contains("Path=/"));
        assertTrue(header.contains("Max-Age=300"));
        assertTrue(header.contains("Secure"));
        assertTrue(header.contains("HttpOnly"));
        assertTrue(header.contains("SameSite=Lax"));

        // Read back by another instance (a new repository with the same secret), a minute later.
        OAuth2AuthorizationRequest loaded = at(T0.plusSeconds(60))
                .loadAuthorizationRequest(callback(valueOf(header), "state-123"));
        assertNotNull(loaded);
        assertEquals(original.getAuthorizationUri(), loaded.getAuthorizationUri());
        assertEquals(original.getClientId(), loaded.getClientId());
        assertEquals(original.getRedirectUri(), loaded.getRedirectUri());
        assertEquals(original.getScopes(), loaded.getScopes());
        assertEquals(original.getState(), loaded.getState());
        assertEquals(original.getAdditionalParameters(), loaded.getAdditionalParameters());
        assertEquals("directory", loaded.<String>getAttribute(OAuth2ParameterNames.REGISTRATION_ID));
        assertEquals(original.getAttributes(), loaded.getAttributes());
        assertEquals(original.getAuthorizationRequestUri(), loaded.getAuthorizationRequestUri());
    }

    @Test
    void tamperedPayloadIsRejected() {
        String value = valueOf(save(repo, request()));
        String[] parts = value.split("\\.");
        String json = new String(Base64.getUrlDecoder().decode(parts[0]));
        String forged = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(json.replace("\"clientId\":\"clinics\"", "\"clientId\":\"evil\"").getBytes());
        assertNull(repo.loadAuthorizationRequest(callback(forged + "." + parts[1], "state-123")));
        assertNull(repo.loadAuthorizationRequest(callback(parts[0] + "." + parts[1].substring(1) + "A", "state-123")));
        assertNull(repo.loadAuthorizationRequest(callback(parts[0], "state-123")));
        assertNull(repo.loadAuthorizationRequest(callback("garbage", "state-123")));
    }

    @Test
    void cookieSignedWithAnotherSecretIsRejected() {
        String value = valueOf(save(new HttpCookieOAuth2AuthorizationRequestRepository(
                "another-secret-another-secret-another-secret", Clock.fixed(T0, ZoneOffset.UTC)), request()));
        assertNull(repo.loadAuthorizationRequest(callback(value, "state-123")));
    }

    @Test
    void expiredCookieIsRejected() {
        String value = valueOf(save(repo, request()));
        assertNotNull(at(T0.plus(Duration.ofSeconds(299))).loadAuthorizationRequest(callback(value, "state-123")));
        assertNull(at(T0.plus(Duration.ofSeconds(301))).loadAuthorizationRequest(callback(value, "state-123")));
    }

    @Test
    void missingCookieOrStateIsNull() {
        assertNull(repo.loadAuthorizationRequest(callback(null, "state-123")));
        String value = valueOf(save(repo, request()));
        assertNull(repo.loadAuthorizationRequest(callback(value, null)));
        assertNull(repo.loadAuthorizationRequest(callback(value, "someone-elses-state")));
    }

    @Test
    void removeReturnsTheRequestAndClearsTheCookie() {
        String value = valueOf(save(repo, request()));
        MockHttpServletResponse response = new MockHttpServletResponse();

        OAuth2AuthorizationRequest removed = repo.removeAuthorizationRequest(callback(value, "state-123"), response);

        assertNotNull(removed);
        assertEquals("state-123", removed.getState());
        String cleared = response.getHeader("Set-Cookie");
        assertNotNull(cleared);
        assertTrue(cleared.startsWith("oauth2_auth_request=;"));
        assertTrue(cleared.contains("Max-Age=0"));
        assertTrue(cleared.contains("Path=/"));
        assertTrue(cleared.contains("Secure"));
        assertTrue(cleared.contains("HttpOnly"));
        assertTrue(cleared.contains("SameSite=Lax"));
    }

    @Test
    void savingNullClearsTheCookie() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        repo.saveAuthorizationRequest(null, new MockHttpServletRequest(), response);
        assertTrue(response.getHeader("Set-Cookie").contains("Max-Age=0"));
    }

    @Test
    void blankSecretIsRefused() {
        assertThrows(IllegalStateException.class, () -> new HttpCookieOAuth2AuthorizationRequestRepository(" "));
    }
}
