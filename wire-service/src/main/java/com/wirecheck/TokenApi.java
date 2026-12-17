package com.wirecheck;

import io.swagger.v3.oas.annotations.Operation;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Exchanges a password for a signed token, so that only this request pays for the bcrypt check. */
@RestController
public class TokenApi {
    static final String ROLES = "roles";
    static final Duration LIFETIME = Duration.ofMinutes(15);
    private static final String ISSUER = "wirecheck";
    private final AuthenticationManager users;
    private final JwtEncoder tokens;
    private final Clock clock;

    TokenApi(AuthenticationManager users, JwtEncoder tokens, Clock clock) {
        this.users = users;
        this.tokens = tokens;
        this.clock = clock;
    }

    @PostMapping(value = "/api/auth/token", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Exchange a username and password for a 15-minute access token",
            description = "Send the token as `Authorization: Bearer <accessToken>` on every /api/v1 request.")
    Token issue(@RequestBody Credentials credentials) {
        if (credentials.username() == null || credentials.password() == null) {
            throw WireProblem.invalid("REQUIRED_FIELD", credentials.username() == null ? "username" : "password",
                    "Provide a username and a password.");
        }
        Authentication user;
        try {
            user = users.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(credentials.username(), credentials.password()));
        } catch (AuthenticationException exception) {
            throw new WireProblem(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "The username or password is wrong.", null);
        }
        List<String> roles = user.getAuthorities().stream().map(authority -> authority.getAuthority().replaceFirst("^ROLE_", "")).sorted().toList();
        Instant now = clock.instant();
        var claims = JwtClaimsSet.builder().issuer(ISSUER).subject(user.getName()).claim(ROLES, roles)
                .issuedAt(now).expiresAt(now.plus(LIFETIME)).build();
        String token = tokens.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        return new Token(token, "Bearer", LIFETIME.toSeconds());
    }

    public record Credentials(String username, String password) {
        /** Keeps the password out of logs and error messages. */
        @Override
        public String toString() {
            return "Credentials[username=" + username + "]";
        }
    }

    public record Token(String accessToken, String tokenType, long expiresIn) {}

    @Configuration
    static class Signing {
        @Bean
        SecretKey tokenKey(@Value("${wirecheck.token.key}") String configured) {
            byte[] key = configured.getBytes(StandardCharsets.UTF_8);
            if (configured.isEmpty()) {
                key = new byte[32];
                new SecureRandom().nextBytes(key);
            } else if (key.length < 32) {
                throw new IllegalArgumentException("WIRECHECK_TOKEN_KEY needs at least 32 characters.");
            }
            return new SecretKeySpec(key, "HmacSHA256");
        }

        @Bean
        JwtEncoder tokenEncoder(SecretKey key) {
            return new NimbusJwtEncoder(new ImmutableSecret<>(key));
        }

        /** Accepts HS256 only, so a token cannot choose a weaker algorithm. */
        @Bean
        JwtDecoder tokenDecoder(SecretKey key, Clock clock) {
            var expiry = new JwtTimestampValidator(Duration.ZERO);
            expiry.setClock(clock);
            var decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
            decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(expiry, new JwtIssuerValidator(ISSUER)));
            return decoder;
        }

        @Bean
        AuthenticationManager passwordCheck(AuthenticationConfiguration configuration) throws Exception {
            return configuration.getAuthenticationManager();
        }
    }
}
