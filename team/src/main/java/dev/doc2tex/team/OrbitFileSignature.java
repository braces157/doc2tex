package dev.doc2tex.team;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class OrbitFileSignature {
    private final KeyPair key;

    OrbitFileSignature() throws GeneralSecurityException {
        key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    }

    record Original(UUID projectId, UUID fileId, String filename, String digest) {
        static Original of(UUID projectId, UUID fileId, String filename, byte[] bytes) {
            try {
                byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
                return new Original(projectId, fileId, filename, HexFormat.of().formatHex(hash));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }

        String statement(UUID signer, String name, Instant at) {
            return String.join("\n", "Orbit file acknowledgement v1", "Project " + projectId, "File " + fileId,
                    "Filename " + filename, "SHA-256 " + digest, "Member " + signer,
                    "Name " + name.replaceAll("\\p{Cc}", " "), "Signed " + at);
        }
    }

    record Receipt(UUID signerId, String signerName, OffsetDateTime signedAt, String digest, byte[] publicKey,
                   byte[] signature) {
        Proof verify(Original original) {
            String statement = original.statement(signerId, signerName, signedAt.toInstant());
            boolean valid;
            try {
                var verifier = Signature.getInstance("Ed25519");
                verifier.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(publicKey)));
                verifier.update(statement.getBytes(StandardCharsets.UTF_8));
                valid = digest.equals(original.digest()) && verifier.verify(signature);
            } catch (GeneralSecurityException e) {
                valid = false;
            }
            return new Proof(this, statement, valid);
        }
    }

    record Proof(Receipt receipt, String statement, boolean valid) {}

    Receipt sign(Original original, Member actor) {
        var now = OffsetDateTime.now().truncatedTo(ChronoUnit.MICROS);
        try {
            var signer = Signature.getInstance("Ed25519");
            signer.initSign(key.getPrivate());
            signer.update(original.statement(actor.id(), actor.name(), now.toInstant()).getBytes(StandardCharsets.UTF_8));
            return new Receipt(actor.id(), actor.name(), now, original.digest(), key.getPublic().getEncoded(), signer.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
