package dev.doc2tex.team;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class AuthRateLimit {
    private final Map<String, Integer> attempts = new HashMap<>();
    private final Clock clock;
    private long minute;

    AuthRateLimit() {
        this(Clock.systemUTC());
    }

    AuthRateLimit(Clock clock) {
        this.clock = clock;
    }

    synchronized void registration(String address) {
        check("register:" + address, 10);
    }

    synchronized void login(String address, String email) {
        check("login:" + address, 30);
        check("account:" + email, 8);
    }

    private void check(String key, int limit) {
        long now = clock.millis() / 60_000;
        if (minute != now) {
            attempts.clear();
            minute = now;
        }
        if (attempts.size() >= 50_000 || attempts.merge(key, 1, Integer::sum) > limit) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts. Try again in a minute.");
        }
    }
}
