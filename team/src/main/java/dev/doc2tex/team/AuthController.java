package dev.doc2tex.team;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class AuthController {
    public record User(UUID id, String name, String email) {}

    public record Session(String token, User user) {
        @Override public String toString() { return "Session[redacted]"; }
    }

    public record Credentials(
            @NotBlank @Email @Size(max = 254) @Pattern(regexp = "\\p{Graph}+") String email,
            @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String password,
            @Size(max = 100) @Pattern(regexp = "[^\\p{Cc}]*") String name) {
        public Credentials {
            if (email != null) email = email.strip().toLowerCase(Locale.ROOT);
        }

        @Override public String toString() { return "Credentials[redacted]"; }
    }

    private record Account(User user, String hash) {
        @Override public String toString() { return "Account[redacted]"; }
    }

    private final JdbcClient db;
    private final BCryptPasswordEncoder passwords;
    private final AuthRateLimit rateLimit;
    private final JwtEncoder tokens;
    private final String dummyHash;

    AuthController(JdbcClient db, BCryptPasswordEncoder passwords, AuthRateLimit rateLimit, JwtEncoder tokens) {
        this.db = db;
        this.passwords = passwords;
        this.rateLimit = rateLimit;
        this.tokens = tokens;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    @PostMapping("/api/auth/register")
    public Session register(@Valid @RequestBody Credentials input, HttpServletRequest request) {
        rateLimit.registration(request.getRemoteAddr());
        if (input.name() == null || input.name().isBlank() || !validPassword(input.password())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Provide a name and a password of at least 8 characters and at most 72 bytes.");
        }
        User user = new User(UUID.randomUUID(), input.name().strip(), input.email());
        int inserted = db.sql("""
                INSERT INTO team_user (id, name, email, password_hash)
                VALUES (?, ?, ?, ?) ON CONFLICT (email) DO NOTHING
                """).params(user.id(), user.name(), user.email(), passwords.encode(input.password())).update();
        if (inserted == 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unable to register with these details");
        }
        return session(user);
    }

    @PostMapping("/api/auth/login")
    public Session login(@Valid @RequestBody Credentials input, HttpServletRequest request) {
        rateLimit.login(request.getRemoteAddr(), input.email());
        if (!validPassword(input.password())) throw invalidLogin();
        var account = db.sql("SELECT id, name, email, password_hash FROM team_user WHERE email = ?")
                .param(input.email())
                .query((rs, row) -> new Account(
                        new User(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("email")),
                        rs.getString("password_hash")))
                .optional();
        if (!passwords.matches(input.password(), account.map(Account::hash).orElse(dummyHash))) {
            throw invalidLogin();
        }
        return session(account.orElseThrow(AuthController::invalidLogin).user());
    }

    @GetMapping("/api/me")
    public User me() {
        return db.sql("SELECT id, name, email FROM team_user WHERE id = ?").param(WorkspaceAccess.userId())
                .query(User.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required"));
    }

    private static boolean validPassword(String password) {
        return password != null && password.length() >= 8 && password.length() <= 72 && !password.isBlank()
                && password.indexOf(0) == -1 && password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    private static ResponseStatusException invalidLogin() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
    }

    private Session session(User user) {
        var now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer(TeamSecurity.ISSUER).subject(user.id().toString())
                .issuedAt(now).expiresAt(now.plus(30, ChronoUnit.MINUTES)).build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        return new Session(tokens.encode(JwtEncoderParameters.from(header, claims)).getTokenValue(), user);
    }
}
