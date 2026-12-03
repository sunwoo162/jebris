-- P2-E: 브라우저 구독 등록 전용. 운영에 적용하려면 별도 승인 필요.
WHENEVER SQLERROR EXIT FAILURE

CREATE TABLE PUSH_SUBSCRIPTION (
    member_id NUMBER NOT NULL,
    device_id VARCHAR2(36) NOT NULL,
    endpoint_url VARCHAR2(2048),
    endpoint_hash VARCHAR2(64),
    browser_key VARCHAR2(87),
    auth_token VARCHAR2(22),
    updated_at TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL,
    revoked_at TIMESTAMP,
    CONSTRAINT pk_push_subscription PRIMARY KEY (member_id, device_id),
    CONSTRAINT uq_push_endpoint_hash UNIQUE (endpoint_hash),
    CONSTRAINT fk_push_member FOREIGN KEY (member_id) REFERENCES MEMBER (member_id) ON DELETE CASCADE,
    CONSTRAINT ck_push_revocation CHECK (
        (revoked_at IS NULL AND endpoint_url IS NOT NULL AND endpoint_hash IS NOT NULL
            AND browser_key IS NOT NULL AND auth_token IS NOT NULL)
        OR (revoked_at IS NOT NULL AND endpoint_url IS NULL AND endpoint_hash IS NULL
            AND browser_key IS NULL AND auth_token IS NULL)
    )
);

EXIT
