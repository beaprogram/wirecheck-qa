package com.wirecheck;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.JdbcUserDetailsManager;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsUtils;

import java.io.IOException;

@Configuration
class SecurityConfig {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UserDetailsService demoUsers(JdbcTemplate jdbc) {
        var users = new JdbcUserDetailsManager(jdbc.getDataSource());
        users.setUsersByUsernameQuery("SELECT username, password_hash, true FROM demo_users WHERE username = ?");
        users.setAuthoritiesByUsernameQuery("SELECT username, 'ROLE_' || role FROM demo_users WHERE username = ?");
        return users;
    }

    @Bean
    @Order(1)
    SecurityFilterChain api(HttpSecurity http, ObjectMapper json) throws Exception {
        AuthenticationEntryPoint signIn = (request, response, error) -> {
            response.addHeader("WWW-Authenticate", "Bearer realm=\"WireCheck\"");
            response.addHeader("WWW-Authenticate", "Basic realm=\"WireCheck\"");
            writeProblem(response, json, HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Sign in with a demo user.");
        };
        http.securityMatcher("/api/**")
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .csrf(csrf -> csrf.disable())
                .oauth2ResourceServer(tokens -> tokens.jwt(jwt -> jwt.jwtAuthenticationConverter(roles()))
                        .authenticationEntryPoint((request, response, error) -> {
                            response.setHeader("WWW-Authenticate", "Bearer realm=\"WireCheck\", error=\"invalid_token\"");
                            writeProblem(response, json, HttpStatus.UNAUTHORIZED, "INVALID_TOKEN",
                                    "The access token is not valid or has expired. Request a new one.");
                        }))
                .httpBasic(basic -> basic.authenticationEntryPoint(signIn))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(signIn).accessDeniedHandler((request, response, error) ->
                        writeProblem(response, json, HttpStatus.FORBIDDEN, "ACCESS_DENIED", "This role cannot perform that action.")))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(request -> "POST".equals(request.getMethod()) && CorsUtils.isCorsRequest(request)).denyAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/token").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/wires", "/api/v1/wires/*/confirm-duplicate").hasRole("MAKER")
                        .requestMatchers(HttpMethod.POST, "/api/v1/wires/*/approve", "/api/v1/wires/*/reject",
                                "/api/v1/wires/*/release").hasRole("CHECKER")
                        .requestMatchers(HttpMethod.POST, "/api/v1/wires/*/compliance-decision", "/api/v1/iso/**").hasRole("COMPLIANCE")
                        .requestMatchers(HttpMethod.POST, "/api/v1/demo-reset").hasRole("OPERATOR")
                        .anyRequest().authenticated());
        return http.build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain browser(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(auth -> auth
                        .requestMatchers("/login", "/wirecheck.css", "/error", "/actuator/health", "/actuator/info",
                                "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/wires/new").hasRole("MAKER")
                        .requestMatchers("/wires/approval-queue").hasRole("CHECKER")
                        .requestMatchers("/wires/compliance-queue").hasRole("COMPLIANCE")
                        .requestMatchers(HttpMethod.POST, "/wires", "/wires/*/confirm-duplicate").hasRole("MAKER")
                        .requestMatchers(HttpMethod.POST, "/wires/*/approve", "/wires/*/reject",
                                "/wires/*/release").hasRole("CHECKER")
                        .requestMatchers(HttpMethod.POST, "/wires/*/compliance-decision").hasRole("COMPLIANCE")
                        .anyRequest().authenticated())
                .formLogin(form -> form.loginPage("/login").defaultSuccessUrl("/wires", true))
                .logout(logout -> logout.logoutSuccessUrl("/login?logout"))
                .csrf(Customizer.withDefaults());
        return http.build();
    }

    private static JwtAuthenticationConverter roles() {
        var authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName(TokenApi.ROLES);
        authorities.setAuthorityPrefix("ROLE_");
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }

    private static void writeProblem(HttpServletResponse response, ObjectMapper json, HttpStatus status,
                                     String code, String detail) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        json.writeValue(response.getOutputStream(), ApiProblems.problem(status, code, detail));
    }
}
