package dev.doc2tex.team;

import dev.doc2tex.team.OrbitSearch.Source;
import dev.doc2tex.team.OrbitSearch.SourceId;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.JsonNode;

final class OrbitEmbeddings {
    private static final double MIN_COSINE = 0.45;
    private static final int BATCH_SIZE = 16;
    private record Key(UUID workspace, UUID project, SourceId source, String digest) {}
    private record Match(Source source, double score) {}

    private final URI endpoint;
    private final String model;
    private final Map<Key, float[]> cache = Collections.synchronizedMap(new LinkedHashMap<>(128, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, float[]> eldest) {
            return size() > 1024;
        }
    });

    OrbitEmbeddings(String origin, String model) {
        new InvoiceOllama(origin, model);
        this.endpoint = URI.create(origin).resolve("/api/embed");
        this.model = model;
    }

    List<Source> rank(UUID workspace, UUID project, String question, List<Source> candidates) throws IOException {
        if (candidates.isEmpty()) return List.of();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        var passages = new LinkedHashMap<Key, Source>();
        var vectors = new HashMap<Key, float[]>();
        var missing = new ArrayList<Key>();
        for (var source : candidates) {
            var key = new Key(workspace, project, source.key(), digest(source.passage()));
            if (passages.putIfAbsent(key, source) != null) continue;
            var vector = cache.get(key);
            if (vector == null) missing.add(key);
            else vectors.put(key, vector);
        }

        var input = new ArrayList<String>();
        input.add(question);
        for (var key : missing) input.add(passages.get(key).passage());
        var embedded = new ArrayList<float[]>();
        for (int start = 0; start < input.size(); start += BATCH_SIZE) {
            var batch = input.subList(start, Math.min(start + BATCH_SIZE, input.size()));
            int remaining = (int) TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (remaining <= 0) throw new IOException("Embedding time limit exceeded");
            // Match the Compose CPU quota even when Ollama sees every host core.
            var rows = OrbitAssistantModel.post(endpoint, Map.of("model", model, "input", batch,
                            "options", Map.of("num_thread", 3, "num_ctx", 1024, "num_batch", 512)),
                    remaining, 1_048_576).path("embeddings");
            if (!rows.isArray() || rows.size() != batch.size()) throw new IOException("Missing embeddings");
            for (var row : rows) embedded.add(normalize(row));
        }
        var query = embedded.getFirst();
        if (embedded.stream().anyMatch(v -> v.length != query.length)) {
            throw new IOException("Inconsistent embedding dimensions");
        }
        if (vectors.values().stream().anyMatch(v -> v.length != query.length)) {
            cache.values().removeIf(v -> v.length != query.length);
            throw new IOException("Embedding model changed");
        }
        for (int i = 0; i < missing.size(); i++) {
            vectors.put(missing.get(i), embedded.get(i + 1));
            cache.put(missing.get(i), embedded.get(i + 1));
        }

        var best = new LinkedHashMap<SourceId, Match>();
        for (var entry : passages.entrySet()) {
            var vector = vectors.get(entry.getKey());
            double score = 0;
            for (int i = 0; i < query.length; i++) score += query[i] * vector[i];
            var source = entry.getValue();
            if (score >= MIN_COSINE) best.merge(source.key(), new Match(source, score),
                    (a, b) -> a.score() >= b.score() ? a : b);
        }
        return best.values().stream().sorted(Comparator.comparingDouble(Match::score).reversed())
                .limit(6).map(Match::source).toList();
    }

    private static float[] normalize(JsonNode row) throws IOException {
        if (!row.isArray() || row.isEmpty() || row.size() > 4096) throw new IOException("Invalid embedding size");
        var vector = new float[row.size()];
        double length = 0;
        for (int i = 0; i < vector.length; i++) {
            var value = row.get(i);
            if (!value.isNumber()) throw new IOException("Invalid embedding component");
            vector[i] = (float) value.asDouble();
            length += (double) vector[i] * vector[i];
        }
        if (length == 0 || !Double.isFinite(length)) throw new IOException("Invalid embedding norm");
        double norm = Math.sqrt(length);
        for (int i = 0; i < vector.length; i++) vector[i] /= norm;
        return vector;
    }

    private static String digest(String text) {
        try {
            var sha = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(sha.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
