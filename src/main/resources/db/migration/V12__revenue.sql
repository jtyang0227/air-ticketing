-- 매출. 항공권을 판 돈은 손님을 태울 때까지 맡아 둔 돈이고, 비행기가 떠난 날을 닫을 때 매출이 된다(docs/정산과-매출.md).
-- 새 표만 더하므로 옛 서버가 예약을 받는 동안에도 돌릴 수 있다. 외래 키가 가리키는 pnr만 표를 만드는 순간 잠근다.
ALTER SESSION SET ddl_lock_timeout = 30;

-- 하루를 닫을 때 쓴다. 닫은 날의 줄은 고치지도 지우지도 않고, 맞지 않아 닫지 못한 날의 줄은 지우고 다시 센다.
-- 태웠거나 타지 않은 구간은 승객마다 한 줄이고, 환불하고 남은 돈은 예약마다 한 줄이라 승객과 구간을 비운다.
-- 쿠폰 번호로 적으면 안 된다. 오는 편을 바꾸면 이미 떠난 가는 편의 쿠폰까지 새 번호를 받아서, 넘긴 구간을 넘기지 않은 것으로 보게 된다.
CREATE TABLE revenue_entry (
  pnr_id         NUMBER(19) NOT NULL REFERENCES pnr,
  passenger_no   NUMBER(2),
  segment_no     NUMBER(2),
  kind           VARCHAR2(7) NOT NULL CHECK (kind IN ('FLOWN', 'NO_SHOW', 'KEPT')),   -- 태움, 타지 않음, 환불하고 남은 돈
  amount         NUMBER(12) NOT NULL CHECK (amount >= 0),
  airport        NUMBER(12) NOT NULL CHECK (airport >= 0),                            -- 손님에게 받아 공항에 낼 돈. 매출이 아니다
  business_date  DATE NOT NULL,                                                       -- 비행기가 떠난 날. KEPT면 환불한 날
  created_at     TIMESTAMP(0) NOT NULL,
  CONSTRAINT revenue_entry_ux UNIQUE (pnr_id, passenger_no, segment_no),              -- 코드가 틀려도 같은 구간을 두 번 넘기지 못한다
  CONSTRAINT revenue_entry_who_ck CHECK (NVL2(passenger_no, 1, 0) = DECODE(kind, 'KEPT', 0, 1) AND NVL2(segment_no, 1, 0) = DECODE(kind, 'KEPT', 0, 1))
);
CREATE INDEX revenue_entry_date_ix ON revenue_entry (business_date, pnr_id, kind, amount, airport);

-- 닫은 하루. 이날까지 맡아 둔 돈을 적어 두어, 다음 날은 처음부터 다시 더하지 않고 여기서 이어 간다.
CREATE TABLE day_closing (
  business_date  DATE PRIMARY KEY,
  held           NUMBER(14) NOT NULL,
  closed_at      TIMESTAMP(0) NOT NULL
);
