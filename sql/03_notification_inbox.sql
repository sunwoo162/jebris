-- =====================================================
--  3단계 (P2-C): jebris 계정으로 실행 — 기회 알림함 테이블 추가 (Oracle 11g XE 호환)
--  MEMBER 1 : N NOTIFICATION(알림함), MEMBER 1 : N NOTIFICATION_OPPORTUNITY(회원별 마지막 기회 revision)
--  만들기만 한다. 기존 테이블과 데이터를 지우거나 바꾸지 않는다.
--  이미 실행한 DB에서 다시 실행하면 ORA-00955로 멈춘다 (아무것도 지우지 않는다).
--  되돌리기는 별도 승인 후 수동으로 한다: NOTIFICATION, NOTIFICATION_OPPORTUNITY, seq_notification.
-- =====================================================
WHENEVER SQLERROR EXIT FAILURE

CREATE SEQUENCE seq_notification START WITH 1 INCREMENT BY 1 NOCACHE;

-- notice_key는 OpportunityBrief.Notice#key 그대로다.
--   NEW_MATCH                     <opportunityId>:NEW_MATCH:first
--   DEADLINE_CHANGED 등            <opportunityId>:<KIND>:<revision>
--   DEADLINE_APPROACHING          <opportunityId>:DEADLINE_APPROACHING:<deadlineId>:<changedAtRevision>:<date[Thh:mm]>:<leadDays>
-- 같은 이벤트를 다시 받거나 리마인더를 반복 계산해도 uq_notification_notice 때문에 행이 늘지 않는다.
CREATE TABLE NOTIFICATION (
    notification_id       NUMBER              NOT NULL,
    member_id             NUMBER              NOT NULL,
    notice_key            VARCHAR2(400 CHAR)  NOT NULL,
    opportunity_id        VARCHAR2(120 CHAR)  NOT NULL,
    opportunity_rev       NUMBER(16)          NOT NULL,
    kind                  VARCHAR2(30)        NOT NULL,
    title                 VARCHAR2(200 CHAR)  NOT NULL,
    message               VARCHAR2(500 CHAR)  NOT NULL,
    deadline_at           VARCHAR2(16),
    previous_deadline_at  VARCHAR2(16),
    created_at            TIMESTAMP           DEFAULT SYSTIMESTAMP NOT NULL,
    read_at               TIMESTAMP,
    CONSTRAINT pk_notification PRIMARY KEY (notification_id),
    CONSTRAINT fk_notification_member FOREIGN KEY (member_id) REFERENCES MEMBER (member_id) ON DELETE CASCADE,
    CONSTRAINT uq_notification_notice UNIQUE (member_id, notice_key),
    CONSTRAINT ck_notification_kind CHECK (kind IN ('NEW_MATCH', 'DEADLINE_CHANGED', 'NEEDS_REVIEW',
        'CANCELLED', 'DEADLINE_APPROACHING', 'RECONFIRMED')),
    CONSTRAINT ck_notification_rev CHECK (opportunity_rev >= 1)
);

-- 회원이 마지막으로 받은 기회 revision. 다음 revision과 비교해 변경 알림을 판단한다.
-- deadlines는 서비스가 만든 JSON 배열(ASCII, 4000바이트 이하)이다.
CREATE TABLE NOTIFICATION_OPPORTUNITY (
    member_id            NUMBER              NOT NULL,
    opportunity_id       VARCHAR2(120 CHAR)  NOT NULL,
    revision             NUMBER(16)          NOT NULL,
    state                VARCHAR2(20)        NOT NULL,
    title                VARCHAR2(200 CHAR)  NOT NULL,
    deadlines            VARCHAR2(4000)      NOT NULL,
    last_open_revision   NUMBER(16),
    last_open_deadlines  VARCHAR2(4000),
    updated_at           TIMESTAMP           DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT pk_notification_opportunity PRIMARY KEY (member_id, opportunity_id),
    CONSTRAINT fk_notif_opp_member FOREIGN KEY (member_id) REFERENCES MEMBER (member_id) ON DELETE CASCADE,
    CONSTRAINT ck_notif_opp_state CHECK (state IN ('OPEN', 'NEEDS_REVIEW', 'CANCELLED')),
    CONSTRAINT ck_notif_opp_revision CHECK (revision >= 1 AND (last_open_revision IS NULL
        OR (last_open_revision BETWEEN 1 AND revision AND last_open_deadlines IS NOT NULL)))
);

CREATE INDEX idx_notif_member_created ON NOTIFICATION (member_id, created_at);

COMMIT;
SELECT table_name FROM user_tables WHERE table_name LIKE 'NOTIFICATION%' ORDER BY table_name;
EXIT
