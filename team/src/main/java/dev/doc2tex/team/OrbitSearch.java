package dev.doc2tex.team;

import java.util.*;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class OrbitSearch {
    record Source(String kind, UUID id, String title, String snippet) {}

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

    List<Source> search(UUID workspaceId, UUID projectId, List<String> primary, List<String> extra) {
        if (primary.isEmpty() && extra.isEmpty()) return List.of();
        return db.sql("""
                WITH project AS (
                  SELECT * FROM orbit_project WHERE workspace_id=:workspace AND id=:project
                ), sources(kind,id,title,body) AS (
                  SELECT 'budget', p.id, p.name || ' budget',
                    concat('Budget ',p.currency,' ',p.budget,'. Spent ',s.spent,'. Remaining ',p.budget-s.spent,
                           '. Allocated ',s.allocated,'. ',p.goal)
                  FROM project p CROSS JOIN LATERAL (
                    SELECT coalesce(sum(amount) FILTER (WHERE kind='EXPENSE'),0) AS spent,
                           coalesce(sum(amount) FILTER (WHERE kind='ALLOCATION'),0) AS allocated
                    FROM orbit_cost WHERE project_id=p.id
                  ) s
                  UNION ALL
                  SELECT 'task', t.id, t.title, concat_ws(' ', t.status, u.name,
                      CASE WHEN t.milestone THEN 'milestone' END,
                      CASE WHEN due_date IS NOT NULL THEN 'due ' || due_date END, t.description)
                  FROM orbit_task t LEFT JOIN team_user u ON u.id=t.assignee_id WHERE t.project_id=:project
                  UNION ALL
                  SELECT 'event', id, title, concat_ws(' ',event_date,details)
                  FROM orbit_event WHERE project_id=:project
                  UNION ALL
                  SELECT 'cost', c.id, c.title, concat_ws(' ',
                      CASE WHEN c.kind='SUBSCRIPTION' THEN 'Monthly expense' ELSE c.kind END,
                      c.category,p.currency,c.amount,c.due_date)
                  FROM orbit_cost c JOIN project p ON c.project_id=p.id
                  UNION ALL
                  SELECT 'invoice', i.id, concat_ws(' ',i.vendor,i.invoice_number,i.filename),
                         concat_ws(' ',i.status,i.currency,i.amount,i.due_date,i.body)
                  FROM orbit_invoice c JOIN invoice i ON i.id=c.invoice_id
                  WHERE c.project_id=:project AND i.workspace_id=:workspace
                  UNION ALL
                  SELECT 'note', id, title, body FROM orbit_note WHERE project_id=:project
                  UNION ALL
                  SELECT 'file', id, filename, body FROM orbit_file WHERE project_id=:project
                ), words AS (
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
}
