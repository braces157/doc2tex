CREATE TABLE orbit_file (
    id uuid PRIMARY KEY,
    project_id uuid NOT NULL REFERENCES orbit_project,
    filename text NOT NULL,
    content bytea NOT NULL CHECK (octet_length(content) BETWEEN 1 AND 10485760),
    body text NOT NULL,
    method text NOT NULL,
    author_id uuid NOT NULL REFERENCES team_user,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX project_files ON orbit_file(project_id, created_at DESC);

CREATE TABLE orbit_file_signature (
    file_id uuid NOT NULL REFERENCES orbit_file,
    signer_id uuid NOT NULL REFERENCES team_user,
    signer_name text NOT NULL,
    signed_at timestamptz NOT NULL,
    digest char(64) NOT NULL,
    public_key bytea NOT NULL,
    signature bytea NOT NULL,
    PRIMARY KEY (file_id, signer_id)
);
