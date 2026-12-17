package dev.doc2tex.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.web.server.ResponseStatusException;

class TeamSecurityTest {
    private final TeamSecurity security = new TeamSecurity();

    @Test
    void rejectsShortOrNonAsciiSecrets() {
        assertThrows(IllegalArgumentException.class, () -> security.jwtKey("short"));
        assertThrows(IllegalArgumentException.class, () -> security.jwtKey("é".repeat(32)));
    }

    @Test
    void rejectsExpiredAndUnboundedTokens() {
        var key = security.jwtKey(UUID.randomUUID().toString());
        var encoder = security.jwtEncoder(key);
        var decoder = security.jwtDecoder(key);
        var claims = JwtClaimsSet.builder().subject(UUID.randomUUID().toString()).issuer(TeamSecurity.ISSUER);
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        var unbounded = encoder.encode(JwtEncoderParameters.from(header, claims.build()));
        var expired = encoder.encode(JwtEncoderParameters.from(header, claims.expiresAt(Instant.now().minusSeconds(5)).build()));
        assertThrows(JwtValidationException.class, () -> decoder.decode(unbounded.getTokenValue()));
        assertThrows(JwtValidationException.class, () -> decoder.decode(expired.getTokenValue()));
    }

    @Test
    void limitsAccountAndSourceIndependently() {
        var limit = new AuthRateLimit(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        for (int i = 0; i < 8; i++) limit.login("ip" + i, "one@example.org");
        tooMany(() -> limit.login("new", "one@example.org"));
        for (int i = 0; i < 30; i++) limit.login("shared", i + "@example.org");
        tooMany(() -> limit.login("shared", "new@example.org"));
        for (int i = 0; i < 10; i++) limit.registration("shared");
        tooMany(() -> limit.registration("shared"));
        limit.registration("other");
    }

    private static void tooMany(Runnable attempt) {
        var exception = assertThrows(ResponseStatusException.class, attempt::run);
        assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }
}
