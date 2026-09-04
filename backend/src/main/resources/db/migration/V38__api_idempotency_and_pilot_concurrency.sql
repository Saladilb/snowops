CREATE TABLE api_idempotency_keys (
    actor varchar(255) NOT NULL,
    operation_name varchar(160) NOT NULL,
    idempotency_key varchar(120) NOT NULL,
    request_sha256 char(64) NOT NULL,
    status varchar(20) NOT NULL,
    response_ciphertext text,
    created_at timestamptz NOT NULL DEFAULT now(),
    completed_at timestamptz,
    expires_at timestamptz NOT NULL,
    PRIMARY KEY (actor, operation_name, idempotency_key),
    CONSTRAINT chk_api_idempotency_status CHECK (status IN ('PENDING','COMPLETED')),
    CONSTRAINT chk_api_idempotency_response CHECK (
        (status = 'PENDING' AND response_ciphertext IS NULL AND completed_at IS NULL)
        OR (status = 'COMPLETED' AND response_ciphertext IS NOT NULL AND completed_at IS NOT NULL)
    )
);

CREATE INDEX idx_api_idempotency_expiry ON api_idempotency_keys(expires_at);
