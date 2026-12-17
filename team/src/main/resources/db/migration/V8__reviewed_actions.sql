CREATE TABLE orbit_action_receipt (
    id uuid PRIMARY KEY,
    project_id uuid NOT NULL REFERENCES orbit_project,
    actor_id uuid NOT NULL REFERENCES team_user,
    selection_hash bytea NOT NULL,
    task_ids jsonb NOT NULL,
    applied_at timestamptz NOT NULL DEFAULT now()
);
