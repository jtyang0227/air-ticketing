-- ---------- 운임 ----------
-- 운임 이름표(fare basis). 등급 하나에 이름표 하나이고, 환불과 변경 규정이 여기에 붙는다.
CREATE TABLE fare_brand (
  booking_class      CHAR(1) PRIMARY KEY,
  fare_basis         VARCHAR2(8) NOT NULL UNIQUE,
  name               VARCHAR2(10 CHAR) NOT NULL,
  child_percent      NUMBER(3) NOT NULL,          -- 어린이는 어른 운임의 몇 퍼센트인지
  ticketing_minutes  NUMBER(6) NOT NULL           -- 예약한 뒤 결제까지 주는 시간
);
INSERT INTO fare_brand VALUES ('Y', 'YFLEX', '일반', 75, 1440);
INSERT INTO fare_brand VALUES ('M', 'MSAVE', '할인', 75, 180);
INSERT INTO fare_brand VALUES ('K', 'KSALE', '특가', 100, 10);

-- 출발까지 min_days일 이상 남았을 때 쓰는 규정. 맞는 줄 가운데 min_days가 가장 큰 줄을 쓴다. -999는 출발한 뒤다.
CREATE TABLE fare_rule (
  fare_basis  VARCHAR2(8) NOT NULL REFERENCES fare_brand (fare_basis),
  category    VARCHAR2(7) NOT NULL CHECK (category IN ('REFUND', 'REISSUE')),
  min_days    NUMBER(4) NOT NULL,
  allowed     NUMBER(1) NOT NULL CHECK (allowed IN (0, 1)),
  fee         NUMBER(10) NOT NULL CHECK (fee >= 0),   -- 승객 한 명, 한 구간마다
  CONSTRAINT fare_rule_pk PRIMARY KEY (fare_basis, category, min_days)
);
INSERT INTO fare_rule VALUES ('YFLEX', 'REFUND',    7, 1,     0);
INSERT INTO fare_rule VALUES ('YFLEX', 'REFUND',    0, 1,  5000);
INSERT INTO fare_rule VALUES ('YFLEX', 'REFUND', -999, 1, 15000);
INSERT INTO fare_rule VALUES ('YFLEX', 'REISSUE',   0, 1,     0);
INSERT INTO fare_rule VALUES ('YFLEX', 'REISSUE',-999, 1, 10000);
INSERT INTO fare_rule VALUES ('MSAVE', 'REFUND',    7, 1,  5000);
INSERT INTO fare_rule VALUES ('MSAVE', 'REFUND',    0, 1, 15000);
INSERT INTO fare_rule VALUES ('MSAVE', 'REFUND', -999, 0,     0);
INSERT INTO fare_rule VALUES ('MSAVE', 'REISSUE',   0, 1, 10000);
INSERT INTO fare_rule VALUES ('MSAVE', 'REISSUE',-999, 0,     0);
INSERT INTO fare_rule VALUES ('KSALE', 'REFUND', -999, 0,     0);
INSERT INTO fare_rule VALUES ('KSALE', 'REISSUE',-999, 0,     0);

-- 구간마다 붙는 세금과 수수료. 금액은 모두 연습용이다.
CREATE TABLE surcharge (
  code        VARCHAR2(4) PRIMARY KEY,
  kind        VARCHAR2(4) NOT NULL CHECK (kind IN ('TAX', 'FEE')),
  name        VARCHAR2(20 CHAR) NOT NULL,
  adult       NUMBER(10) NOT NULL,
  child       NUMBER(10) NOT NULL,
  infant      NUMBER(10) NOT NULL,
  refundable  NUMBER(1) NOT NULL CHECK (refundable IN (0, 1))
);
INSERT INTO surcharge VALUES ('BP', 'TAX', '공항시설사용료', 4000, 2000, 0, 1);
INSERT INTO surcharge VALUES ('YQ', 'TAX', '유류할증료',     7700, 7700, 0, 1);
INSERT INTO surcharge VALUES ('OB', 'FEE', '예매수수료',     1000, 1000, 0, 0);

-- 편과 등급마다의 어른 운임
ALTER TABLE inventory ADD amount NUMBER(10);
UPDATE inventory SET amount = CASE booking_class WHEN 'Y' THEN 89000 WHEN 'M' THEN 62000 ELSE 29900 END;
ALTER TABLE inventory MODIFY amount NOT NULL;

-- ---------- 예약 ----------
ALTER TABLE pnr DROP CONSTRAINT pnr_status_ck;
ALTER TABLE pnr ADD CONSTRAINT pnr_status_ck
  CHECK (status IN ('WAITLISTED', 'HELD', 'TICKETING', 'TICKETED', 'CANCELLED'));
ALTER TABLE pnr ADD cancel_reason VARCHAR2(12) CHECK (cancel_reason IN ('REQUEST', 'TIME_LIMIT', 'VOID', 'REFUND'));
-- 시한을 살필 예약만 들어 있는 작은 인덱스. 발권했거나 취소한 예약은 값이 비어 들어가지 않는다.
CREATE INDEX pnr_limit_ix ON pnr (CASE WHEN status IN ('HELD', 'WAITLISTED') THEN ticketing_limit END);

ALTER TABLE passenger ADD birth_date DATE;

-- 예약에 매겨 저장한 값(업계 말로 TST). 고치지 않고, 여정이 바뀌면 새로 하나 만들어 가장 나중 것을 쓴다.
CREATE TABLE stored_fare (
  id         NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  pnr_id     NUMBER(19) NOT NULL REFERENCES pnr,
  total      NUMBER(12) NOT NULL,
  priced_at  TIMESTAMP(0) NOT NULL
);
CREATE INDEX stored_fare_pnr_ix ON stored_fare (pnr_id);

CREATE TABLE stored_fare_item (
  stored_fare_id  NUMBER(19) NOT NULL REFERENCES stored_fare,
  passenger_no    NUMBER(2) NOT NULL,
  segment_no      NUMBER(2) NOT NULL,
  code            VARCHAR2(8) NOT NULL,             -- 운임이면 이름표, 아니면 세금이나 수수료 번호
  kind            VARCHAR2(4) NOT NULL CHECK (kind IN ('FARE', 'TAX', 'FEE')),
  amount          NUMBER(10) NOT NULL CHECK (amount >= 0),
  refundable      NUMBER(1) NOT NULL CHECK (refundable IN (0, 1)),
  CONSTRAINT stored_fare_item_pk PRIMARY KEY (stored_fare_id, passenger_no, segment_no, code)
);

-- ---------- 결제 ----------
-- 돈이 한 번 움직일 때마다 한 줄. 승인도 취소도 고치지 않고 새 줄로 남긴다.
CREATE TABLE payment (
  id               NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,   -- 결제 회사에 보내는 주문번호
  pnr_id           NUMBER(19) NOT NULL REFERENCES pnr,
  type             VARCHAR2(7) NOT NULL CHECK (type IN ('APPROVE', 'CANCEL')),
  purpose          VARCHAR2(8) NOT NULL CHECK (purpose IN ('ISSUE', 'REISSUE', 'VOID', 'REFUND', 'UNDO')),
  approve_id       NUMBER(19) REFERENCES payment,                         -- 취소면 원래 승인
  amount           NUMBER(12) NOT NULL CHECK (amount > 0),
  status           VARCHAR2(9) NOT NULL CHECK (status IN ('REQUESTED', 'DONE', 'FAILED', 'UNKNOWN')),
  idempotency_key  VARCHAR2(64) UNIQUE,                                   -- 같은 요청이 두 번 와도 한 번만 받는다
  card_last4       CHAR(4),
  pg_no            VARCHAR2(20),
  reason           VARCHAR2(100 CHAR),
  requested_at     TIMESTAMP(3) NOT NULL,
  finished_at      TIMESTAMP(3),
  CONSTRAINT payment_approve_ck CHECK (
    (type = 'CANCEL' AND approve_id IS NOT NULL) OR (type = 'APPROVE' AND approve_id IS NULL))
);
CREATE INDEX payment_pnr_ix ON payment (pnr_id);
CREATE INDEX payment_approve_ix ON payment (approve_id);
CREATE INDEX payment_open_ix ON payment (CASE WHEN status IN ('REQUESTED', 'UNKNOWN') THEN requested_at END);

-- 결제 회사가 가진 기록이라고 치는 표. 결제 회사 흉내(pg 패키지)와 정산만 읽는다.
CREATE TABLE pg_transaction (
  pg_no           VARCHAR2(20) PRIMARY KEY,
  order_no        NUMBER(19) NOT NULL UNIQUE,
  type            VARCHAR2(7) NOT NULL CHECK (type IN ('APPROVE', 'CANCEL')),
  original_pg_no  VARCHAR2(20) REFERENCES pg_transaction,
  amount          NUMBER(12) NOT NULL CHECK (amount > 0),
  done_at         TIMESTAMP(3) NOT NULL
);

-- ---------- 항공권 ----------
CREATE SEQUENCE ticket_no_seq CACHE 100;

CREATE TABLE ticket (
  ticket_no       CHAR(13) PRIMARY KEY,
  pnr_id          NUMBER(19) NOT NULL,
  passenger_no    NUMBER(2) NOT NULL,
  stored_fare_id  NUMBER(19) NOT NULL REFERENCES stored_fare,
  status          VARCHAR2(9) NOT NULL CHECK (status IN ('ISSUED', 'VOID', 'REFUNDED', 'EXCHANGED')),
  original_no     CHAR(13) REFERENCES ticket,         -- 재발행이면 원래 항공권
  issued_at       TIMESTAMP(0) NOT NULL,
  CONSTRAINT ticket_passenger_fk FOREIGN KEY (pnr_id, passenger_no) REFERENCES passenger
);
CREATE INDEX ticket_pnr_ix ON ticket (pnr_id, passenger_no);
-- 한 승객에게 살아 있는 항공권은 하나뿐이다. 코드가 틀려도 두 번 발권되지 않게 막는 마지막 자물쇠다.
CREATE UNIQUE INDEX ticket_live_ux ON ticket (CASE WHEN status = 'ISSUED' THEN pnr_id END,
                                              CASE WHEN status = 'ISSUED' THEN passenger_no END);

CREATE TABLE coupon (
  ticket_no      CHAR(13) NOT NULL REFERENCES ticket,
  coupon_no      NUMBER(1) NOT NULL,
  segment_no     NUMBER(2) NOT NULL,
  flight_id      NUMBER(19) NOT NULL REFERENCES flight,
  booking_class  CHAR(1) NOT NULL,
  status         CHAR(4) NOT NULL CHECK (status IN ('OPEN', 'CKIN', 'LFTD', 'FLWN', 'VOID', 'RFND', 'EXCH')),
  CONSTRAINT coupon_pk PRIMARY KEY (ticket_no, coupon_no)
);
CREATE INDEX coupon_flight_ix ON coupon (flight_id);

-- 항공권을 팔거나 되돌린 금액. 항공권 상태를 바꾸는 트랜잭션 안에서 함께 쓴다.
CREATE TABLE sales_entry (
  id             NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  pnr_id         NUMBER(19) NOT NULL REFERENCES pnr,
  kind           VARCHAR2(7) NOT NULL CHECK (kind IN ('ISSUE', 'REISSUE', 'VOID', 'REFUND')),
  amount         NUMBER(12) NOT NULL,               -- 판매는 더하기, 되돌림은 빼기
  business_date  DATE NOT NULL,
  created_at     TIMESTAMP(0) NOT NULL
);
CREATE INDEX sales_entry_date_ix ON sales_entry (business_date);
CREATE INDEX sales_entry_pnr_ix ON sales_entry (pnr_id);

-- 추가 요금을 결제하는 동안의 재발행. 서버가 꺼졌다 켜져도 이어서 끝내거나 되돌릴 수 있게 적어 둔다.
CREATE TABLE reissue (
  id              NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  pnr_id          NUMBER(19) NOT NULL REFERENCES pnr,
  segment_no      NUMBER(2) NOT NULL,
  flight_id       NUMBER(19) NOT NULL,
  booking_class   CHAR(1) NOT NULL,
  payment_id      NUMBER(19) NOT NULL UNIQUE REFERENCES payment,
  status          VARCHAR2(7) NOT NULL CHECK (status IN ('PENDING', 'DONE', 'FAILED')),
  CONSTRAINT reissue_inventory_fk FOREIGN KEY (flight_id, booking_class) REFERENCES inventory
);
CREATE INDEX reissue_pnr_ix ON reissue (pnr_id);

-- 기계가 혼자 끝내지 못해 직원이 볼 일
CREATE TABLE work_queue (
  id          NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  kind        VARCHAR2(20) NOT NULL CHECK (kind IN ('TIME_LIMIT', 'WAITLIST_CONFIRMED', 'PAYMENT')),
  pnr_id      NUMBER(19) REFERENCES pnr,
  note        VARCHAR2(200 CHAR) NOT NULL,
  created_at  TIMESTAMP(0) NOT NULL,
  closed_at   TIMESTAMP(0)
);
CREATE INDEX work_queue_pnr_ix ON work_queue (pnr_id);
