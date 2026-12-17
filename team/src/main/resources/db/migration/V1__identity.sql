CREATE TABLE team_user (
    id uuid PRIMARY KEY,
    name varchar(100) NOT NULL,
    email varchar(254) NOT NULL UNIQUE,
    password_hash text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE workspace (
    id uuid PRIMARY KEY,
    name varchar(100) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE workspace_member (
    workspace_id uuid NOT NULL REFERENCES workspace(id) ON DELETE CASCADE,
    user_id uuid NOT NULL REFERENCES team_user(id),
    role text NOT NULL CHECK (role IN ('OWNER', 'REVIEWER', 'SUBMITTER')),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (workspace_id, user_id)
);

CREATE UNIQUE INDEX workspace_one_owner ON workspace_member (workspace_id) WHERE role = 'OWNER';
CREATE INDEX workspace_member_by_user ON workspace_member (user_id);
