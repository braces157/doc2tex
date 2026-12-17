ALTER TABLE orbit_form ADD COLUMN link_hash text UNIQUE;
ALTER TABLE orbit_form ADD UNIQUE (project_id, id);
ALTER TABLE orbit_channel ADD UNIQUE (project_id, id);
ALTER TABLE orbit_task ADD UNIQUE (project_id, id);
ALTER TABLE orbit_note ADD UNIQUE (project_id, id);

CREATE TABLE orbit_response (
    id uuid PRIMARY KEY,
    project_id uuid NOT NULL,
    form_id uuid NOT NULL,
    author_id uuid REFERENCES team_user,
    answers jsonb NOT NULL,
    status text NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','APPROVED','REJECTED')),
    reviewer_id uuid REFERENCES team_user,
    created_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (project_id, form_id) REFERENCES orbit_form(project_id, id) ON DELETE CASCADE
);
CREATE INDEX orbit_response_form ON orbit_response(project_id, form_id, created_at DESC);

CREATE TABLE orbit_message (
    id bigserial PRIMARY KEY,
    project_id uuid NOT NULL,
    channel_id uuid,
    task_id uuid,
    note_id uuid,
    author_id uuid REFERENCES team_user,
    body text NOT NULL,
    reply_to bigint REFERENCES orbit_message ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (num_nonnulls(channel_id, task_id, note_id) = 1),
    FOREIGN KEY (project_id, channel_id) REFERENCES orbit_channel(project_id, id) ON DELETE CASCADE,
    FOREIGN KEY (project_id, task_id) REFERENCES orbit_task(project_id, id) ON DELETE CASCADE,
    FOREIGN KEY (project_id, note_id) REFERENCES orbit_note(project_id, id) ON DELETE CASCADE
);
CREATE INDEX orbit_thread ON orbit_message(project_id, channel_id, task_id, note_id, id DESC);
CREATE TABLE orbit_mention (
    user_id uuid NOT NULL REFERENCES team_user,
    message_id bigint NOT NULL REFERENCES orbit_message ON DELETE CASCADE,
    PRIMARY KEY (user_id, message_id)
);

CREATE TABLE orbit_rule (
    id uuid PRIMARY KEY,
    project_id uuid NOT NULL REFERENCES orbit_project,
    event text NOT NULL CHECK (event IN ('FORM_RESPONSE', 'TASK_DONE', 'EXPENSE_ADDED', 'FILE_ADDED', 'NOTE_CREATED', 'INVOICE_LINKED')),
    action text NOT NULL CHECK (action IN ('TASK_CREATED','MESSAGE_POSTED')),
    channel_id uuid,
    content text NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    runs bigint NOT NULL DEFAULT 0,
    last_run timestamptz,
    CHECK ((action = 'MESSAGE_POSTED') = (channel_id IS NOT NULL)),
    FOREIGN KEY (project_id, channel_id) REFERENCES orbit_channel(project_id, id),
    UNIQUE NULLS NOT DISTINCT (project_id, event, action, channel_id, content)
);

CREATE FUNCTION orbit_run_rules() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    rule orbit_rule%ROWTYPE;
BEGIN
    FOR rule IN SELECT * FROM orbit_rule
        WHERE project_id = NEW.project_id AND enabled AND event = NEW.kind ORDER BY id FOR UPDATE
    LOOP
        IF rule.action = 'TASK_CREATED' THEN
            INSERT INTO orbit_task(id, project_id, title, description)
            VALUES (gen_random_uuid(), NEW.project_id, rule.content, NEW.description);
        ELSE
            INSERT INTO orbit_message(project_id, channel_id, body)
            VALUES (NEW.project_id, rule.channel_id, rule.content || E'\n' || NEW.description);
        END IF;
        UPDATE orbit_rule SET runs = runs + 1, last_run = clock_timestamp()
        WHERE project_id = NEW.project_id AND id = rule.id;
        INSERT INTO orbit_activity(project_id, kind, description)
        VALUES (NEW.project_id, rule.action, CASE WHEN rule.action = 'TASK_CREATED'
            THEN 'Automation created a task' ELSE 'Automation posted a message' END);
    END LOOP;
    RETURN NEW;
END;
$$;

CREATE TRIGGER orbit_automation AFTER INSERT ON orbit_activity
    FOR EACH ROW WHEN (NEW.kind NOT IN ('TASK_CREATED', 'MESSAGE_POSTED'))
    EXECUTE FUNCTION orbit_run_rules();
