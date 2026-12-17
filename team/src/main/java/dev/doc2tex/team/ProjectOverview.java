package dev.doc2tex.team;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/projects/{projectId}")
class ProjectOverview {
    private final ProjectAccess access;
    private final JdbcClient db;
    ProjectOverview(ProjectAccess access, JdbcClient db) {
        this.access = access;
        this.db = db;
    }

    record Activity(String who, String kind, String description, Instant at) {}
    record Upcoming(UUID id, String title, LocalDate due, String kind, String person, boolean mine) {}
    record Load(String name, long total, long done) {}
    record Slice(String category, String amount) {}
    record Summary(long version, long tasks, long done, long overdue, long mine, long milestones, long notes,
                   long forms, String allocated, String spent, String recurring, String remaining,
                   List<Activity> recent, List<Upcoming> upcoming, List<Load> workload, List<Slice> spending,
                   List<ProjectRisk> risks) {}

    record Pulse(long activity, long revision) {}

    @GetMapping("/pulse")
    Pulse pulse(@PathVariable UUID workspaceId, @PathVariable UUID projectId) {
        access.require(workspaceId, projectId);
        return db.sql("""
                SELECT (SELECT count(*) FROM orbit_activity WHERE project_id=p.id) AS activity, revision
                FROM orbit_project p WHERE id=?
                """).param(projectId).query(Pulse.class).single();
    }

    @GetMapping("/overview")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    Summary read(@PathVariable UUID workspaceId, @PathVariable UUID projectId) {
        Member actor = access.require(workspaceId, projectId);
        var recent = db.sql("""
                SELECT coalesce(u.name,'Workflow') AS who, a.kind, a.description, a.created_at
                FROM orbit_activity a LEFT JOIN team_user u ON a.actor_id=u.id
                WHERE a.project_id=? ORDER BY a.id DESC LIMIT 12
                """).param(projectId).query((rs,n) -> new Activity(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getTimestamp(4).toInstant())).list();
        var upcoming = db.sql("""
                SELECT t.id, t.title, t.due_date AS due, CASE WHEN t.milestone THEN 'Milestone' ELSE 'Task' END AS kind,
                    coalesce(u.name,'Unassigned') AS person, (t.assignee_id IS NOT DISTINCT FROM ?) AS mine
                FROM orbit_task t LEFT JOIN team_user u ON t.assignee_id=u.id
                WHERE t.project_id=? AND t.status<>'DONE'
                UNION ALL SELECT id,title,event_date,'Event','Everyone',false FROM orbit_event WHERE project_id=? AND event_date>=current_date
                UNION ALL SELECT id,title,due_date,'Renewal','Finance',false FROM orbit_cost
                    WHERE project_id=? AND kind='SUBSCRIPTION' AND due_date IS NOT NULL
                ORDER BY due ASC NULLS LAST,mine DESC,id LIMIT 10
                """).params(actor.id(),projectId,projectId,projectId).query(Upcoming.class).list();
        var workload = db.sql("""
                SELECT coalesce(u.name,'Unassigned') AS name,count(*) AS total,count(*) FILTER (WHERE t.status='DONE') AS done
                FROM orbit_task t LEFT JOIN team_user u ON t.assignee_id=u.id WHERE t.project_id=?
                GROUP BY u.id,u.name ORDER BY count(*) DESC,name
                """).param(projectId).query(Load.class).list();
        var window = db.sql("""
                SELECT current_date AS today,start_date,end_date,budget,currency FROM orbit_project WHERE id=?
                """).param(projectId).query(ProjectRisk.Window.class).single();
        var open = db.sql("""
                SELECT t.id,t.title,t.due_date,t.assignee_id,u.name AS person,t.depends_on
                FROM orbit_task t LEFT JOIN team_user u ON t.assignee_id=u.id
                WHERE t.project_id=? AND t.status<>'DONE' ORDER BY t.due_date NULLS LAST,t.id
                """).param(projectId).query(ProjectRisk.OpenTask.class).list();
        var categories = db.sql("""
                SELECT min(category) AS category,sum(amount) FILTER (WHERE kind='EXPENSE') AS spent,
                       coalesce(sum(amount) FILTER (WHERE kind='ALLOCATION'),0) AS allocated,
                       (array_agg(id ORDER BY amount DESC,id) FILTER (WHERE kind='ALLOCATION'))[1] AS allocation_id
                FROM orbit_cost WHERE project_id=? AND kind IN ('EXPENSE','ALLOCATION')
                GROUP BY lower(category) HAVING count(*) FILTER (WHERE kind='EXPENSE')>0
                ORDER BY spent DESC,lower(category)
                """).param(projectId).query(ProjectRisk.Category.class).list();
        var spending = categories.stream().map(c -> new Slice(c.category(), c.spent().toPlainString())).toList();
        var risks = ProjectRisk.detect(window, open, categories);
        return db.sql("""
                SELECT (SELECT count(*) FROM orbit_activity WHERE project_id=:id),
                       count(*), count(*) FILTER (WHERE status='DONE'),
                       count(*) FILTER (WHERE status<>'DONE' AND due_date<current_date),
                       count(*) FILTER (WHERE status<>'DONE' AND assignee_id=:actor),
                       count(*) FILTER (WHERE milestone AND status<>'DONE'),
                       (SELECT count(*) FROM orbit_note WHERE project_id=:id),
                       (SELECT count(*) FROM orbit_form WHERE project_id=:id AND open),
                       (SELECT coalesce(sum(amount),0) FROM orbit_cost WHERE project_id=:id AND kind='ALLOCATION'),
                       (SELECT coalesce(sum(amount),0) FROM orbit_cost WHERE project_id=:id AND kind='EXPENSE'),
                       (SELECT coalesce(sum(amount),0) FROM orbit_cost WHERE project_id=:id AND kind='SUBSCRIPTION')
                FROM orbit_task WHERE project_id=:id
                """).param("id",projectId).param("actor",actor.id()).query((rs,n) -> new Summary(
                        rs.getLong(1),rs.getLong(2),rs.getLong(3),rs.getLong(4),rs.getLong(5),rs.getLong(6),rs.getLong(7),
                        rs.getLong(8),rs.getString(9),rs.getString(10),rs.getString(11),
                        window.budget().subtract(rs.getBigDecimal(10)).toPlainString(),recent,upcoming,workload,spending,risks)).single();
    }
}
