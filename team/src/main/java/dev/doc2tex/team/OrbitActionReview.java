package dev.doc2tex.team;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.SecretKey;

import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import static dev.doc2tex.team.OrbitActionController.*;
import static dev.doc2tex.team.OrbitActionPlanner.Kind;

@Component
final class OrbitActionReview {
    record Evidence(UUID taskId, Long revision, String passage) {}
    record Snapshot(UUID id, UUID actorId, UUID projectId, long projectRevision, long expiresAt,
                    Kind kind, Source source, List<Evidence> evidence) {}

    private final SecretKey key;
    private final JsonMapper json;

    OrbitActionReview(SecretKey key, JsonMapper json) {
        this.key = key;
        this.json = json;
    }

    String sign(Snapshot review) {
        var encoder = Base64.getUrlEncoder().withoutPadding();
        byte[] data = json.writeValueAsBytes(review);
        return encoder.encodeToString(data) + "." + encoder.encodeToString(mac("preview", data));
    }

    Snapshot verify(String token) {
        int separator = token.indexOf('.');
        if (separator < 1) throw stale();
        try {
            var decoder = Base64.getUrlDecoder();
            byte[] data = decoder.decode(token.substring(0, separator));
            byte[] signature = decoder.decode(token.substring(separator + 1));
            if (!MessageDigest.isEqual(signature, mac("preview", data))) throw stale();
            return json.readValue(data, Snapshot.class);
        } catch (IllegalArgumentException e) {
            throw stale();
        }
    }

    byte[] fingerprint(List<Selection> selected) {
        return mac("selection", json.writeValueAsBytes(selected));
    }

    private byte[] mac(String purpose, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update(("orbit-actions/" + purpose + "/v1:").getBytes(StandardCharsets.US_ASCII));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
