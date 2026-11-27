package com.zenlocare.clinics.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Provides the shared OAuth2 login cookie repository (a plain class, identical in every app). */
@Configuration
public class OAuth2LoginCookieConfig {

    @Bean
    public HttpCookieOAuth2AuthorizationRequestRepository httpCookieOAuth2AuthorizationRequestRepository(
            @Value("${jwt.secret}") String jwtSecret) {
        return new HttpCookieOAuth2AuthorizationRequestRepository(jwtSecret);
    }
}
