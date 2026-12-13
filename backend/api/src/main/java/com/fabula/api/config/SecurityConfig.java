package com.fabula.api.config;

import com.fabula.api.auth.SessionAuthFilter;
import com.fabula.api.auth.SessionResolver;
import com.fabula.api.common.ErrorBody;
import com.fabula.api.common.JsonErrors;
import com.fabula.api.common.RateLimitFilter;
import java.util.Arrays;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
public class SecurityConfig {

    /** Endpoints that work without a session. */
    private static final String[] PUBLIC = {
        "/health", "/docs", "/docs/**", "/swagger-ui/**", "/error",
        "/api/v1/auth/register-workspace", "/api/v1/auth/login", "/api/v1/auth/select-workspace",
        "/api/v1/auth/password-reset/**", "/api/v1/invitations/**",
    };

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, SessionResolver resolver, AppProperties props) throws Exception {
        http.csrf(c -> c.disable()) // bearer tokens, no cookies
                .cors(c -> {})
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(b -> b.disable())
                .formLogin(f -> f.disable())
                .logout(l -> l.disable())
                .addFilterBefore(new RateLimitFilter(props.authRateLimitPerMinute()), AnonymousAuthenticationFilter.class)
                .addFilterBefore(new SessionAuthFilter(resolver), AnonymousAuthenticationFilter.class)
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) -> {
                            boolean invalid = req.getAttribute(SessionAuthFilter.INVALID_SESSION_ATTR) != null;
                            JsonErrors.write(res, 401, invalid
                                    ? new ErrorBody("SESSION_INVALID", "Session is invalid or expired")
                                    : new ErrorBody("UNAUTHORIZED", "Missing bearer token"));
                        })
                        .accessDeniedHandler((req, res, ex) ->
                                JsonErrors.write(res, 403, new ErrorBody("FORBIDDEN", "You do not have permission to do this"))))
                .authorizeHttpRequests(a -> a
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(PUBLIC).permitAll()
                        .anyRequest().authenticated());
        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8(); // argon2id, salted (BR-18, NFR-SEC-04)
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(AppProperties props) {
        CorsConfiguration cors = new CorsConfiguration();
        String origins = props.corsOrigins() == null ? "*" : props.corsOrigins().trim();
        if (origins.equals("*")) {
            cors.setAllowedOriginPatterns(List.of("*"));
        } else {
            cors.setAllowedOrigins(Arrays.stream(origins.split(",")).map(String::trim).toList());
        }
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(List.of("*"));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return source;
    }
}
