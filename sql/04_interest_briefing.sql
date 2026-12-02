-- =====================================================
--  4단계 (P2-D): jebris 계정으로 실행 — 관심·브리핑·조용한 시간 테이블 추가 (Oracle 11g XE 호환)
--  03_notification_inbox.sql 다음에 실행한다 (NOTIFICATION을 참조한다).
--  MEMBER 1 : N INTEREST_OPPORTUNITY(회원별 기회 결정), MEMBER 1 : 0..1 INTEREST_SETTING(알림 설정)
--  MEMBER 1 : N BRIEFING_RUN(전달일별 브리핑 1건), NOTIFICATION 1 : 0..1 NOTIFICATION_DELIVERY(전달 방식)
--  만들기만 한다. 기존 테이블과 데이터를 지우거나 바꾸지 않는다.
--  이미 실행한 DB에서 다시 실행하면 ORA-00955로 멈춘다 (아무것도 지우지 않는다).
--  되돌리기는 별도 승인 후 수동으로 한다:
--    NOTIFICATION_DELIVERY, BRIEFING_RUN, INTEREST_SETTING, INTEREST_OPPORTUNITY.
-- =====================================================
WHENEVER SQLERROR EXIT FAILURE

-- 회원이 기회 하나에 대해 고른 결정 (OpportunityBrief.Interest.fromPreferences의 네 인자, D12).
-- 네 표시가 모두 0이면 행을 두지 않는다 (서비스가 지운다).
CREATE TABLE INTEREST_OPPORTUNITY (
    member_id       NUMBER              NOT NULL,
    opportunity_id  VARCHAR2(120 CHAR)  NOT NULL,
    tracked         NUMBER(1)           DEFAULT 0 NOT NULL,
    saved           NUMBER(1)           DEFAULT 0 NOT NULL,
    applying        NUMBER(1)           DEFAULT 0 NOT NULL,
    dismissed       NUMBER(1)           DEFAULT 0 NOT NULL,
    updated_at      TIMESTAMP           DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT pk_interest_opportunity PRIMARY KEY (member_id, opportunity_id),
    CONSTRAINT fk_interest_opp_member FOREIGN KEY (member_id) REFERENCES MEMBER (member_id) ON DELETE CASCADE,
    CONSTRAINT ck_interest_opp_flags CHECK (tracked IN (0, 1) AND saved IN (0, 1)
        AND applying IN (0, 1) AND dismissed IN (0, 1))
);

-- 회원별 알림 설정. 시각은 서울 기준 자정부터의 분(0~1439). 행이 없으면 서비스 기본값을 쓴다
-- (추천 켜짐, 브리핑 07:00 켜짐, 조용한 시간 22:00~07:00 켜짐, 음성 꺼짐, 조용한 시간 긴급 예외 꺼짐).
CREATE TABLE INTEREST_SETTING (
    member_id           NUMBER     NOT NULL,
    recommend_on        NUMBER(1)  NOT NULL,
    briefing_on         NUMBER(1)  NOT NULL,
    briefing_minute     NUMBER(4)  NOT NULL,
    quiet_on            NUMBER(1)  NOT NULL,
    quiet_start_minute  NUMBER(4)  NOT NULL,
    quiet_end_minute    NUMBER(4)  NOT NULL,
    voice_on            NUMBER(1)  NOT NULL,
    urgent_in_quiet     NUMBER(1)  NOT NULL,
    updated_at          TIMESTAMP  DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT pk_interest_setting PRIMARY KEY (member_id),
    CONSTRAINT fk_interest_setting_member FOREIGN KEY (member_id) REFERENCES MEMBER (member_id) ON DELETE CASCADE,
    CONSTRAINT ck_interest_setting_flags CHECK (recommend_on IN (0, 1) AND briefing_on IN (0, 1)
        AND quiet_on IN (0, 1) AND voice_on IN (0, 1) AND urgent_in_quiet IN (0, 1)),
    CONSTRAINT ck_interest_setting_minutes CHECK (briefing_minute BETWEEN 0 AND 1439
        AND quiet_start_minute BETWEEN 0 AND 1439 AND quiet_end_minute BETWEEN 0 AND 1439
        AND (quiet_on = 0 OR quiet_start_minute <> quiet_end_minute))
);

-- 전달일(서울)마다 브리핑 1건. 기본 키가 같은 날 두 번째 브리핑을 막는다.
CREATE TABLE BRIEFING_RUN (
    member_id      NUMBER     NOT NULL,
    briefing_date  DATE       NOT NULL,
    notice_count   NUMBER(6)  NOT NULL,
    created_at     TIMESTAMP  DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT pk_briefing_run PRIMARY KEY (member_id, briefing_date),
    CONSTRAINT fk_briefing_run_member FOREIGN KEY (member_id) REFERENCES MEMBER (member_id) ON DELETE CASCADE,
    CONSTRAINT ck_briefing_run_count CHECK (notice_count >= 0)
);

-- 알림마다 전달 방식을 한 번만 정한다: IMMEDIATE(바로), BRIEFING(그날 브리핑에 묶음), INBOX(알림함에만).
-- 아직 행이 없는 알림은 조용한 시간이나 브리핑 시각을 기다리는 중이다.
CREATE TABLE NOTIFICATION_DELIVERY (
    member_id        NUMBER        NOT NULL,
    notification_id  NUMBER        NOT NULL,
    mode             VARCHAR2(10)  NOT NULL,
    briefing_date    DATE,
    delivered_at     TIMESTAMP     DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT pk_notification_delivery PRIMARY KEY (member_id, notification_id),
    CONSTRAINT fk_notif_delivery_member FOREIGN KEY (member_id) REFERENCES MEMBER (member_id) ON DELETE CASCADE,
    CONSTRAINT fk_notif_delivery_notice FOREIGN KEY (notification_id)
        REFERENCES NOTIFICATION (notification_id) ON DELETE CASCADE,
    CONSTRAINT ck_notif_delivery_mode CHECK ((mode = 'BRIEFING' AND briefing_date IS NOT NULL)
        OR (mode IN ('IMMEDIATE', 'INBOX') AND briefing_date IS NULL))
);

CREATE INDEX idx_notif_delivery_briefing ON NOTIFICATION_DELIVERY (member_id, briefing_date);

COMMIT;
SELECT table_name FROM user_tables
 WHERE table_name IN ('INTEREST_OPPORTUNITY', 'INTEREST_SETTING', 'BRIEFING_RUN', 'NOTIFICATION_DELIVERY')
 ORDER BY table_name;
EXIT
