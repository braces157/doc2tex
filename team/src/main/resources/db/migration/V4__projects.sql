CREATE TABLE orbit_project (
    id uuid PRIMARY KEY,
    workspace_id uuid NOT NULL REFERENCES workspace,
    name text NOT NULL,
    goal text NOT NULL,
    currency char(3) NOT NULL,
    budget numeric(16,2) NOT NULL CHECK (budget >= 0),
    start_date date NOT NULL,
    end_date date NOT NULL CHECK (end_date >= start_date),
    created_by uuid NOT NULL REFERENCES team_user,
    created_at timestamptz NOT NULL DEFAULT now(),
    revision bigint NOT NULL DEFAULT 0
);
CREATE INDEX project_workspace ON orbit_project(workspace_id, created_at DESC);

CREATE TABLE orbit_activity (
    id bigserial PRIMARY KEY,
    project_id uuid NOT NULL REFERENCES orbit_project,
    actor_id uuid REFERENCES team_user,
    kind text NOT NULL,
    description text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX project_activity ON orbit_activity(project_id, id DESC);

CREATE TABLE orbit_task (
    id uuid PRIMARY KEY,
    project_id uuid NOT NULL REFERENCES orbit_project,
    title text NOT NULL,
    description text NOT NULL DEFAULT '',
    assignee_id uuid REFERENCES team_user,
    due_date date,
    status text NOT NULL DEFAULT 'TODO' CHECK (status IN ('TODO','DOING','DONE')),
    milestone boolean NOT NULL DEFAULT false,
    depends_on uuid REFERENCES orbit_task(id),
    repeat_days integer NOT NULL DEFAULT 0,
    revision bigint NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX project_work ON orbit_task(project_id, status, due_date);
CREATE TABLE orbit_event (
    id uuid PRIMARY KEY, project_id uuid NOT NULL REFERENCES orbit_project,
    title text NOT NULL, event_date date NOT NULL, details text NOT NULL DEFAULT '',
    created_at timestamptz NOT NULL DEFAULT now(), revision bigint NOT NULL DEFAULT 0
);
CREATE INDEX project_schedule ON orbit_event(project_id, event_date);

CREATE TABLE orbit_cost (
    id uuid PRIMARY KEY, project_id uuid NOT NULL REFERENCES orbit_project,
    title text NOT NULL, category text NOT NULL,
    amount numeric(16,2) NOT NULL CHECK (amount > 0),
    kind text NOT NULL CHECK (kind IN ('ALLOCATION','EXPENSE','SUBSCRIPTION')),
    paid_by uuid REFERENCES team_user, split_between uuid[] NOT NULL DEFAULT '{}',
    invoice_id uuid UNIQUE REFERENCES invoice(id), due_date date,
    created_at timestamptz NOT NULL DEFAULT now(), revision bigint NOT NULL DEFAULT 0
);
CREATE INDEX project_costs ON orbit_cost(project_id, kind);

CREATE TABLE orbit_invoice (
    invoice_id uuid PRIMARY KEY REFERENCES invoice,
    project_id uuid NOT NULL REFERENCES orbit_project,
    linked_by uuid NOT NULL REFERENCES team_user
);
CREATE INDEX project_bills ON orbit_invoice(project_id);

CREATE TABLE orbit_note (
    id uuid PRIMARY KEY, project_id uuid NOT NULL REFERENCES orbit_project,
    title text NOT NULL, body text NOT NULL, author_id uuid NOT NULL REFERENCES team_user,
    revision bigint NOT NULL DEFAULT 0, updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX project_notes ON orbit_note(project_id, updated_at DESC);

CREATE TABLE orbit_channel (
    id uuid PRIMARY KEY, project_id uuid NOT NULL REFERENCES orbit_project,
    name text NOT NULL, UNIQUE (project_id, name)
);
CREATE TABLE orbit_form (
    id uuid PRIMARY KEY, project_id uuid NOT NULL REFERENCES orbit_project,
    title text NOT NULL, questions jsonb NOT NULL, open boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX project_forms ON orbit_form(project_id);

CREATE TABLE orbit_template (
    id uuid PRIMARY KEY, workspace_id uuid NOT NULL REFERENCES workspace,
    name text NOT NULL, plan jsonb NOT NULL, author_id uuid NOT NULL REFERENCES team_user,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX workspace_templates ON orbit_template(workspace_id, created_at DESC);
CREATE TABLE orbit_github_import (
    project_id uuid NOT NULL REFERENCES orbit_project, issue_url text NOT NULL,
    task_id uuid NOT NULL REFERENCES orbit_task ON DELETE CASCADE,
    PRIMARY KEY (project_id, issue_url)
);
