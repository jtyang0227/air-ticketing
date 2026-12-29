-- 결항과 지연.

-- 옛 서버가 예약을 받는 동안에도 돌린다. Oracle은 표 바꾸기를 되돌리지 못해 도중에 실패하면 반쯤 바뀐 채로 남으므로, 두 가지를 지킨다(docs/서버-바꾸기.md).
-- 1. 그 표에 쓰던 트랜잭션이 끝나기를 기다린다. 기본값은 기다리지 않고 바로 실패하는 것이다.
-- 2. 문장 하나는 손님이 쓰는 표를 하나만 잠근다. 외래 키도 가리키는 표를 잠그므로, 둘을 한꺼번에 가리키면 예약과 서로 기다리다 실패한다.
ALTER SESSION SET ddl_lock_timeout = 30;

-- 지연은 예정 시각을 고치지 않고 늦어지는 시간만 따로 적는다. 결항한 편은 되살리지 않는다. 다시 띄우면 새 편이다.
ALTER TABLE flight ADD (
  delay_minutes  NUMBER(4) DEFAULT 0 NOT NULL CONSTRAINT flight_delay_ck CHECK (delay_minutes BETWEEN 0 AND 1439),
  cancelled_at   TIMESTAMP(0)
);

-- 결항하면 남은 좌석을 0으로 만들고 닫는다. 닫힌 줄에는 돌아오는 좌석도 더하지 않으므로 다시 팔리지 않는다.
-- 결항을 모르는 옛 서버는 환불하면서 좌석을 더하려고 하므로, 데이터베이스가 한 번 더 막는다.
ALTER TABLE inventory ADD (
  closed         NUMBER(1) DEFAULT 0 NOT NULL CHECK (closed IN (0, 1)),
  CONSTRAINT inventory_closed_ck CHECK (closed = 0 OR available = 0)
);

-- 결항이나 지연 때문에 수수료 없이 바꾸거나 낸 돈을 모두 돌려받을 수 있는 구간
ALTER TABLE pnr_segment ADD waived NUMBER(1) DEFAULT 0 NOT NULL CONSTRAINT pnr_segment_waived_ck CHECK (waived IN (0, 1));

-- 결항이나 지연을 알린 기록. 같은 편에 또 생기면 새 줄을 더하고, 가장 나중 줄만 따른다.
CREATE TABLE disruption (
  id             NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  flight_id      NUMBER(19) NOT NULL REFERENCES flight,
  kind           VARCHAR2(6) NOT NULL CHECK (kind IN ('CANCEL', 'DELAY')),
  reason         VARCHAR2(11) NOT NULL CHECK (reason IN ('WEATHER', 'AIRPORT', 'CONNECTION', 'MAINTENANCE', 'AIRLINE')),
  delay_minutes  NUMBER(4) NOT NULL,
  announced_at   TIMESTAMP(0) NOT NULL
);
CREATE INDEX disruption_flight_ix ON disruption (flight_id);

-- 손님에게 보낼 문자. 예약을 바꾸는 트랜잭션 안에서 함께 적고, 보내는 일은 그 뒤에 한다.
CREATE TABLE notice (
  id          NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  pnr_id      NUMBER(19) NOT NULL REFERENCES pnr,
  flight_id   NUMBER(19) NOT NULL,
  body        VARCHAR2(300 CHAR) NOT NULL,
  created_at  TIMESTAMP(3) NOT NULL,
  try_at      TIMESTAMP(3),                   -- 이때부터 보낼 수 있다. 보내기 전에 같은 편의 새 소식이 생기면 비워서 보내지 않는다
  sent_at     TIMESTAMP(3)
);
ALTER TABLE notice ADD FOREIGN KEY (flight_id) REFERENCES flight;
CREATE INDEX notice_unsent_ix ON notice (CASE WHEN sent_at IS NULL THEN try_at END);
CREATE INDEX notice_pnr_ix ON notice (pnr_id);

-- 결항이나 지연으로 예약 하나를 어떻게 했는지. 이 줄이 있으면 이미 처리한 예약이므로, 두 번 옮기거나 두 번 알리지 않는다.
CREATE TABLE disruption_pnr (
  disruption_id  NUMBER(19) NOT NULL REFERENCES disruption,
  pnr_id         NUMBER(19) NOT NULL REFERENCES pnr,
  segment_no     NUMBER(2) NOT NULL,
  outcome        VARCHAR2(6) NOT NULL CHECK (outcome IN ('MOVED', 'CHOICE', 'CLOSED', 'TOLD')),
  to_flight_id   NUMBER(19),                            -- 옮겨 준 편
  notice_id      NUMBER(19) NOT NULL REFERENCES notice,
  handled_at     TIMESTAMP(3) NOT NULL,
  CONSTRAINT disruption_pnr_pk PRIMARY KEY (disruption_id, pnr_id)
);
ALTER TABLE disruption_pnr ADD FOREIGN KEY (to_flight_id) REFERENCES flight;
CREATE INDEX disruption_pnr_pnr_ix ON disruption_pnr (pnr_id);

-- 문자 회사가 가진 기록이라고 치는 표. 문자 회사 흉내만 쓴다.
CREATE TABLE sms_message (
  notice_id    NUMBER(19) PRIMARY KEY,        -- 같은 번호로 두 번 부탁받아도 한 번만 보낸다
  phone        VARCHAR2(20) NOT NULL,
  body         VARCHAR2(300 CHAR) NOT NULL,
  received_at  TIMESTAMP(3) NOT NULL
);

-- 예약을 닫은 까닭에 결항을 더한다. V3에서 이 조건에 이름을 붙이지 않아 내용으로 찾아 지운다.
BEGIN
  FOR c IN (SELECT constraint_name FROM user_constraints
             WHERE table_name = 'PNR' AND search_condition_vc LIKE 'cancel_reason IN (%') LOOP
    EXECUTE IMMEDIATE 'ALTER TABLE pnr DROP CONSTRAINT ' || c.constraint_name;
  END LOOP;
END;
/
ALTER TABLE pnr ADD CONSTRAINT pnr_cancel_reason_ck CHECK (cancel_reason IN ('REQUEST', 'TIME_LIMIT', 'VOID', 'REFUND', 'DISRUPTION'));
