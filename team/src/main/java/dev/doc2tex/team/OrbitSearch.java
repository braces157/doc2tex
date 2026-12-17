package dev.doc2tex.team;

import java.util.*;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class OrbitSearch {
    record SourceId(String kind, UUID id) {}
    record Source(String kind, UUID id, String title, String snippet) {
        SourceId key() { return new SourceId(kind, id); }
        String passage() { return title + "\n" + snippet; }
    }

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}\\p{N}]+");
    private static final Set<String> STOP = Set.of("the","for","from","and","our","any","what","when","how",
            "with","who","which","are","was","has","have","about","does","this","that","project","show","can",
            "all","please","find","give","much","where","will","why","tell","into","been","did","there","you");
    private static final Map<String,String> TERMS = Map.ofEntries(
            Map.entry("tasks","task"), Map.entry("events","event"), Map.entry("invoices","invoice"),
            Map.entry("notes","note"), Map.entry("files","file"), Map.entry("expenses","expense"),
            Map.entry("costs","cost"), Map.entry("spending","spent"), Map.entry("deadlines","due"),
            Map.entry("deadline","due"), Map.entry("meetings","meeting"), Map.entry("milestones","milestone"));

    private final JdbcClient db;

    OrbitSearch(JdbcClient db) {
        this.db = db;
    }

    static List<String> terms(String question) {
        return WORD.matcher(question.toLowerCase(Locale.ROOT)).results().map(m -> m.group())
                .filter(word -> word.length() <= 80 && !STOP.contains(word))
                .filter(word -> word.length() > 2 || !word.matches("[a-z]+"))
                .map(word -> TERMS.getOrDefault(word, word)).distinct().limit(12).toList();
    }

    private static final String SOURCES = """
                WITH project AS (
                  SELECT * FROM orbit_project WHERE workspace_id=:workspace AND id=:project
                ), sources(kind,id,changed,title,body) AS (
                  SELECT 'budget', p.id, p.created_at, p.name || ' budget',
                    concat('Budget ',p.currency,' ',p.budget,'. Spent ',s.spent,'. Remaining ',p.budget-s.spent,
                           '. Allocated ',s.allocated,'. ',p.goal)
                  FROM project p CROSS JOIN LATERAL (
                    SELECT coalesce(sum(amount) FILTER (WHERE kind='EXPENSE'),0) AS spent,
                           coalesce(sum(amount) FILTER (WHERE kind='ALLOCATION'),0) AS allocated
                    FROM orbit_cost WHERE project_id=p.id
                  ) s
                  UNION ALL
                  SELECT 'task', t.id, t.created_at, t.title, concat_ws(' ', t.status, u.name,
                      CASE WHEN t.milestone THEN 'milestone' END,
                      CASE WHEN due_date IS NOT NULL THEN 'due ' || due_date END, t.description)
                  FROM orbit_task t JOIN project p ON t.project_id=p.id LEFT JOIN team_user u ON u.id=t.assignee_id
                  UNION ALL
                  SELECT 'event', id, created_at, title, concat_ws(' ',event_date,details)
                  FROM orbit_event WHERE project_id=(SELECT id FROM project)
                  UNION ALL
                  SELECT 'cost', c.id, c.created_at, c.title, concat_ws(' ',
                      CASE WHEN c.kind='SUBSCRIPTION' THEN 'Monthly expense' ELSE c.kind END,
                      c.category,p.currency,c.amount,c.due_date)
                  FROM orbit_cost c JOIN project p ON c.project_id=p.id
                  UNION ALL
                  SELECT 'invoice', i.id, i.updated_at, concat_ws(' ',i.vendor,i.invoice_number,i.filename),
                         concat_ws(' ',i.status,i.currency,i.amount,i.due_date,i.body)
                  FROM orbit_invoice c JOIN invoice i ON i.id=c.invoice_id
                  WHERE c.project_id=(SELECT id FROM project) AND i.workspace_id=:workspace
                  UNION ALL
                  SELECT 'note', id, updated_at, title, body FROM orbit_note WHERE project_id=(SELECT id FROM project)
                  UNION ALL
                  SELECT 'file', id, created_at, filename, body FROM orbit_file WHERE project_id=(SELECT id FROM project)
                )
                """;

    List<Source> search(UUID workspaceId, UUID projectId, List<String> primary, List<String> extra) {
        if (primary.isEmpty() && extra.isEmpty()) return List.of();
        return db.sql(SOURCES + """
                , words AS (
                  SELECT unnest(string_to_array(:terms, ' ')) AS word, 4 AS weight
                  UNION ALL SELECT unnest(string_to_array(:extra, ' ')), 1
                )
                SELECT kind,id,title,substr(body,greatest(1,matched.start_at-90),400) AS snippet
                FROM sources s CROSS JOIN LATERAL (
                  SELECT sum(weight * CASE WHEN strpos(lower(s.title),word)>0 THEN 3
                             WHEN s.kind=word THEN 2 ELSE 1 END) AS score,
                         (array_agg(pos ORDER BY weight DESC, length(word) DESC) FILTER (WHERE pos>0))[1] AS start_at
                  FROM words CROSS JOIN LATERAL (SELECT strpos(lower(s.body),word) AS pos) loc
                  WHERE (pos>0 OR strpos(lower(s.title),word)>0 OR s.kind=word)
                    AND (weight=4 OR s.kind=word OR (s.title || ' ' || s.body) ~* ('\\m' || word || '\\M'))
                ) matched
                WHERE matched.score>0 ORDER BY matched.score DESC,kind,id LIMIT 12
                """).param("workspace", workspaceId).param("project", projectId)
                .param("terms", String.join(" ", primary)).param("extra", String.join(" ", extra))
                .query(Source.class).list();
    }

    List<Source> candidates(UUID workspaceId, UUID projectId) {
        // Give each kind and document a turn before taking deeper overlapping passages.
        return db.sql(SOURCES + """
                , recent AS (
                  SELECT *, row_number() OVER (PARTITION BY kind ORDER BY changed DESC,id) AS priority
                  FROM sources ORDER BY priority,changed DESC,kind,id LIMIT 48
                ), documents AS (
                  SELECT *, greatest(0,length(body)-400) AS tail FROM recent
                ), windows AS (
                  SELECT *, least(47,(tail+319)/320) AS steps FROM documents
                )
                SELECT kind,id,title,substr(body,1+n*tail/greatest(1,steps),400) AS snippet
                FROM windows CROSS JOIN LATERAL generate_series(0,steps) AS chunks(n)
                ORDER BY CASE WHEN n=0 THEN 0 WHEN n=steps THEN 1 ELSE n+1 END,
                         priority,changed DESC,kind,id LIMIT 48
                """).param("workspace", workspaceId).param("project", projectId).query(Source.class).list();
    }

    static List<Source> fuse(List<Source> keywords, List<Source> semantic, List<String> terms) {
        // Weighted reciprocal ranks favor keywords and preserve their exact-match excerpts.
        var sources = new LinkedHashMap<SourceId, Source>();
        var scores = new HashMap<SourceId, Double>();
        for (int i = 0; i < keywords.size(); i++) {
            var source = keywords.get(i);
            sources.put(source.key(), source);
            scores.put(source.key(), 1.0 / (i + 1));
        }
        for (int i = 0; i < semantic.size(); i++) {
            var source = semantic.get(i);
            var match = sources.get(source.key());
            if (match == null || terms.stream().noneMatch(match.snippet().toLowerCase(Locale.ROOT)::contains)) {
                sources.put(source.key(), source);
            }
            scores.merge(source.key(), 0.8 / (i + 1), Double::sum);
        }
        return sources.values().stream()
                .sorted(Comparator.comparingDouble((Source s) -> scores.get(s.key())).reversed())
                .limit(12).toList();
    }
}
