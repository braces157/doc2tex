CREATE TABLE invoice (
    id uuid PRIMARY KEY,
    workspace_id uuid NOT NULL REFERENCES workspace(id),
    submitted_by uuid NOT NULL REFERENCES team_user(id),
    filename varchar(200) NOT NULL,
    content bytea NOT NULL CHECK (octet_length(content) BETWEEN 1 AND 10485760),
    digest char(64) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    status varchar(16) NOT NULL DEFAULT 'QUEUED'
        CHECK (status IN ('QUEUED','PROCESSING','DRAFT','IN_REVIEW','APPROVED','REJECTED','FAILED')),
    revision bigint NOT NULL DEFAULT 0,
    dispatch_at timestamptz DEFAULT now(),
    attempts integer NOT NULL DEFAULT 0,
    error varchar(300),
    method varchar(64),
    body text NOT NULL DEFAULT '',
    evidence jsonb NOT NULL DEFAULT '{}',
    vendor varchar(160),
    invoice_number varchar(80),
    vendor_key text,
    number_key text,
    amount numeric(16,2) CHECK (amount > 0),
    currency char(3),
    due_date date,
    UNIQUE (workspace_id, digest),
    CHECK (status NOT IN ('IN_REVIEW','APPROVED') OR
           (vendor_key IS NOT NULL AND number_key IS NOT NULL AND amount IS NOT NULL
            AND currency IS NOT NULL AND due_date IS NOT NULL))
);

CREATE UNIQUE INDEX invoice_one_payable ON invoice (workspace_id, vendor_key, number_key)
    WHERE status IN ('IN_REVIEW','APPROVED');
CREATE INDEX invoice_worklist ON invoice (workspace_id, updated_at DESC, id);
CREATE INDEX invoice_dispatch ON invoice (dispatch_at) WHERE dispatch_at IS NOT NULL;
CREATE INDEX invoice_search ON invoice USING gin (to_tsvector('simple', body));

CREATE TABLE invoice_event (
    invoice_id uuid NOT NULL REFERENCES invoice(id),
    revision bigint NOT NULL,
    actor_id uuid REFERENCES team_user(id),
    action varchar(32) NOT NULL,
    at timestamptz NOT NULL DEFAULT clock_timestamp(),
    comment varchar(1000) NOT NULL DEFAULT '',
    PRIMARY KEY (invoice_id, revision)
);
