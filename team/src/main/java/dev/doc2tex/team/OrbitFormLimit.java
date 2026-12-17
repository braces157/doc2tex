package dev.doc2tex.team;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class OrbitFormLimit {
    private final Map<String, Integer> attempts = new HashMap<>();
    private final Clock clock;
    private long minute;

    OrbitFormLimit() {
        this(Clock.systemUTC());
    }

    OrbitFormLimit(Clock clock) {
        this.clock = clock;
    }

    synchronized void check(String address, boolean write) {
        long now = clock.millis() / 60_000;
        if (minute != now) {
            attempts.clear();
            minute = now;
        }
        String key = (write ? "submit:" : "read:") + address;
        if (attempts.size() >= 50_000 || attempts.merge(key, 1, Integer::sum) > (write ? 10 : 60)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many requests. Try again in a minute.");
        }
    }
}
