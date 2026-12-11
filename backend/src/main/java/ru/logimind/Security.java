package ru.logimind;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@Configuration
@EnableMethodSecurity
class Security {
    static final String ISSUER = "logimind";

    @Bean SecretKey tokenKey(@Value("${logimind.jwt-secret:}") String secret,
                            @Value("${logimind.demo}") boolean demo) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0 && demo) {
            bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
        }
        if (bytes.length < 32) throw new IllegalStateException("JWT_SECRET requires at least 32 bytes");
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    @Bean JwtEncoder encoder(SecretKey key) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(key));
    }

    @Bean JwtDecoder decoder(SecretKey key) {
        var decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(ISSUER));
        return decoder;
    }

    @Bean PasswordEncoder passwords() {
        return new BCryptPasswordEncoder();
    }

    @Bean SecurityFilterChain apiSecurity(HttpSecurity http, Store store) throws Exception {
        return http
            .csrf(csrf -> csrf.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/health", "/api/v1/auth/login", "/api/v1/auth/config", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                .anyRequest().authenticated())
            .oauth2ResourceServer(resource -> resource.jwt(config -> config.jwtAuthenticationConverter(jwt -> {
                long id = Long.parseLong(jwt.getSubject());
                var account = store.rows("""
                    SELECT r.name FROM users u JOIN roles r ON r.id=u.role_id WHERE u.id=? AND u.enabled
                    """, id).stream().findFirst();
                if (account.isEmpty()) throw new BadCredentialsException("Учётная запись недоступна");
                return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_" + account.get().get("name"))));
            })))
            .build();
    }

    static long actor(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }
}

@RestController
class AuthApi {
    private final Accounts accounts;
    private final PasswordEncoder passwords;
    private final JwtEncoder tokens;
    private final Store store;
    private final String dummyHash;
    private final boolean demo;

    AuthApi(Accounts accounts, PasswordEncoder passwords, JwtEncoder tokens, Store store, @Value("${logimind.demo}") boolean demo) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.tokens = tokens;
        this.store = store;
        this.demo = demo;
        this.dummyHash = passwords.encode("unused-credential");
    }

    record Login(@NotBlank @Size(max = 80) String username, @NotBlank @Size(max = 72) String password) {}

    @SecurityRequirements
    @GetMapping("/api/v1/auth/config")
    Map<String, Boolean> config() { return Map.of("demo", demo); }

    @SecurityRequirements
    @GetMapping("/health")
    Map<String, Object> health() {
        return store.one("SELECT 'ok' AS status");
    }

    @SecurityRequirements
    @PostMapping("/api/v1/auth/login")
    Map<String, Object> login(@Valid @RequestBody Login body) {
        var account = accounts.findByUsername(body.username()).orElse(null);
        var matches = body.password().getBytes(StandardCharsets.UTF_8).length <= 72
            && passwords.matches(body.password(), account == null ? dummyHash : account.passwordHash);
        if (!matches || account == null || !account.enabled) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Проверьте логин и пароль");
        }
        var now = Instant.now();
        var jwt = tokens.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
            JwtClaimsSet.builder().issuer(Security.ISSUER).subject(account.id.toString())
                .issuedAt(now).expiresAt(now.plus(Duration.ofHours(2))).build()));
        store.audit(account.id, "LOGIN", "USER", account.id, Map.of());
        return Map.of("token", jwt.getTokenValue(), "user", profile(account.id));
    }

    @GetMapping("/api/v1/auth/me")
    Map<String, Object> me(@AuthenticationPrincipal Jwt jwt) {
        return profile(Security.actor(jwt));
    }

    private Map<String, Object> profile(long id) {
        return store.one("""
            SELECT u.id,u.username,u.full_name,u.email,r.name AS role
            FROM users u JOIN roles r ON u.role_id=r.id WHERE u.id=?
            """, id);
    }
}
