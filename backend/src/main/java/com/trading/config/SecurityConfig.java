package com.trading.config;

import com.trading.auth.JwtFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {
    private final JwtFilter jwtFilter;

    @Value("${cors.allowed-origins}") private String allowedOrigins;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsSource()))
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                            "/api/auth/login", "/api/auth/logout", "/api/auth/health",
                            "/api/auth/token", "/api/auth/refresh", "/api/auth/revoke",
                            "/api/auth/password/forgot", "/api/auth/password/reset"
                        ).permitAll()
                        .requestMatchers("/api/zerodha/callback").permitAll()
                        // One-tap link from the Telegram reminder: the link token is the credential.
                        .requestMatchers(HttpMethod.POST, "/api/zerodha/quick-connect/totp",
                                "/api/zerodha/quick-connect/start").permitAll()
                        // Mailjet event callbacks: checked against their own basic-auth credentials.
                        .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/webhooks/mailjet").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        // Signals are shared by every user and auto-traded: only admins create or change them.
                        // (Per-user routes such as /api/signals/{id}/skip and bulk place-order stay open.)
                        .requestMatchers(HttpMethod.POST, "/api/signals", "/api/signals/sync",
                                "/api/signals/bulk/cancel", "/api/signals/bulk/closing-basis").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/signals/*").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/signals/*").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/instagram/import",
                                "/api/instagram/trades/add-to-signals", "/api/instagram/trades/delete").hasRole("ADMIN")
                        .requestMatchers("/actuator/health").permitAll()
                        .requestMatchers("/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**").permitAll()
                        .anyRequest().authenticated())
                .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    CorsConfigurationSource corsSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(Arrays.asList(allowedOrigins.split(",")));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", config);
        source.registerCorsConfiguration("/actuator/**", config);
        return source;
    }
}
