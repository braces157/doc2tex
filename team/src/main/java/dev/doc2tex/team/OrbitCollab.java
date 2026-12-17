package dev.doc2tex.team;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/workspaces/{workspaceId}/projects/{projectId}")
public class OrbitCollab {
    private final ProjectAccess access;
    private final JdbcClient db;

    OrbitCollab(ProjectAccess access, JdbcClient db) {
        this.access = access;
        this.db = db;
    }

    record Id(UUID id) {}
    record Channel(UUID id, String name) {}
    record NewChannel(String name) {}
    record Post(String focus, String body, Long replyTo) {}
    record Message(long id, String focus, String author, String body, OffsetDateTime createdAt,
                   Long replyTo, String quote) {}
    record Chat(List<Channel> channels, String focus, String title, List<Message> messages, boolean more) {}

    static Member manager(Member actor) {
        if (!actor.role().equals("OWNER") && !actor.role().equals("REVIEWER")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only owners and reviewers can do this.");
        }
        return actor;
    }

    static String text(String value, int max, String field) {
        if (value == null || value.isBlank() || value.length() > max || value.indexOf('\0') >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " must contain 1 to " + max + " characters.");
        }
        return value.strip();
    }

    static List<Channel> channels(JdbcClient db, UUID projectId) {
        return db.sql("SELECT id, name FROM orbit_channel WHERE project_id=? ORDER BY lower(name) <> 'general', name")
                .param(projectId).query(Channel.class).list();
    }

    @PostMapping("/channels")
    @Transactional
    Id channel(@PathVariable UUID workspaceId, @PathVariable UUID projectId, @RequestBody NewChannel input) {
        var actor = access.require(workspaceId, projectId);
        String name = text(input.name, 50, "Channel name");
        UUID id = UUID.randomUUID();
        int count = db.sql("INSERT INTO orbit_channel(id,project_id,name) VALUES (?,?,?) ON CONFLICT DO NOTHING")
                .params(id, projectId, name).update();
        if (count == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "That channel already exists.");
        access.activity(projectId, actor.id(), "CHANNEL_CREATED", "Created #" + name);
        return new Id(id);
    }

    private record Topic(String column, UUID id, String title) {}

    private Topic topic(UUID projectId, String focus) {
        String table = "channel";
        String raw = focus;
        if (focus.startsWith("note:") || focus.startsWith("task:")) {
            table = focus.startsWith("note:") ? "note" : "task";
            raw = focus.substring(5);
        }
        UUID id;
        try {
            id = UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a conversation.");
        }
        String title = table.equals("channel") ? "name" : "title";
        String sql = "SELECT " + title + " FROM orbit_" + table + " WHERE project_id=? AND id=? FOR KEY SHARE";
        String name = db.sql(sql).params(projectId, id).query(String.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation not found."));
        return new Topic(table + "_id", id, name);
    }

    private static final String MESSAGES = """
            SELECT m.id, coalesce(m.channel_id::text, 'task:' || m.task_id, 'note:' || m.note_id) AS focus,
                   coalesce(u.name,'Orbit automation') AS author, m.body, m.created_at, m.reply_to,
                   left(parent.body, 140) AS quote
            FROM orbit_message m
            LEFT JOIN team_user u ON u.id=m.author_id
            LEFT JOIN orbit_message parent ON parent.id=m.reply_to AND parent.project_id=m.project_id
            """;

    @GetMapping("/chat")
    Chat chat(@PathVariable UUID workspaceId, @PathVariable UUID projectId,
              @RequestParam(defaultValue = "") String focus,
              @RequestParam(defaultValue = "9223372036854775807") long before) {
        var actor = access.require(workspaceId, projectId);
        var channels = channels(db, projectId);
        if (focus.isEmpty() && !channels.isEmpty()) focus = channels.getFirst().id.toString();
        if (focus.isEmpty()) return new Chat(channels, "", "", List.of(), false);
        List<Message> messages;
        String title;
        if (focus.equals("mentions")) {
            title = "Mentions";
            messages = db.sql(MESSAGES + """
                    JOIN orbit_mention tag ON tag.message_id=m.id
                    WHERE m.project_id=? AND tag.user_id=? AND m.id < ? ORDER BY m.id DESC LIMIT 51
                    """).params(projectId, actor.id(), before).query(Message.class).list();
        } else {
            var topic = topic(projectId, focus);
            title = topic.title;
            messages = db.sql(MESSAGES + " WHERE m.project_id=? AND m." + topic.column
                    + "=? AND m.id < ? ORDER BY m.id DESC LIMIT 51")
                    .params(projectId, topic.id, before).query(Message.class).list();
        }
        return new Chat(channels, focus, title, messages.subList(0, Math.min(50, messages.size())), messages.size() > 50);
    }

    @PostMapping("/chat")
    @Transactional
    java.util.Map<String, Long> send(@PathVariable UUID workspaceId, @PathVariable UUID projectId,
                                     @RequestBody Post post) {
        var actor = access.require(workspaceId, projectId);
        String body = text(post.body, 2000, "Message");
        Topic topic = topic(projectId, text(post.focus, 42, "Conversation"));
        if (post.replyTo != null && !db.sql("SELECT EXISTS(SELECT 1 FROM orbit_message WHERE project_id=? AND "
                + topic.column + "=? AND id=?)").params(projectId, topic.id, post.replyTo).query(Boolean.class).single()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a message from this conversation.");
        }
        long id = db.sql("INSERT INTO orbit_message(project_id," + topic.column
                + ",author_id,body,reply_to) VALUES (?,?,?,?,?) RETURNING id")
                .params(projectId, topic.id, actor.id(), body, post.replyTo).query(Long.class).single();
        if (body.contains("@")) {
            var members = db.sql("""
                    SELECT u.id, u.name, u.email, m.role FROM workspace_member m JOIN team_user u ON u.id=m.user_id
                    WHERE m.workspace_id=?
                    """).param(workspaceId).query(Member.class).list();
            for (Member member : members) {
                if (mentions(body, member)) {
                    db.sql("INSERT INTO orbit_mention(user_id,message_id) VALUES (?,?)").params(member.id(), id).update();
                }
            }
        }
        access.activity(projectId, actor.id(), "MESSAGE_POSTED", "Posted in " + topic.title);
        return java.util.Map.of("id", id);
    }

    static boolean mentions(String body, Member member) {
        return Pattern.compile("(?iu)(?<![\\p{L}\\p{N}_])@(?:" + Pattern.quote(member.email()) + "|"
                + Pattern.quote(member.name()) + ")(?=$|[\\s,!?;:]|\\.(?=\\s|$))").matcher(body).find();
    }
}
