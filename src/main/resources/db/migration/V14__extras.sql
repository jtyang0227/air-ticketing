-- 부가서비스. 발권한 뒤에 더 사는 위탁 수하물과 자리다. 항공사는 이것도 항공권처럼 번호가 있는 문서(EMD)로 판다.
ALTER SESSION SET ddl_lock_timeout = 30;

-- 상품마다 돈을 받지 않고 맡아 주는 짐의 무게. 기내에 들고 타는 짐은 상품이 달라도 같다.
ALTER TABLE fare_brand ADD bag_kg NUMBER(2) DEFAULT 0 NOT NULL;
UPDATE fare_brand SET bag_kg = 15 WHERE booking_class IN ('Y', 'M');

CREATE TABLE extra (
  doc_no        CHAR(13) PRIMARY KEY,                                                                       -- 항공권 번호와 같은 줄에서 뽑는다
  pnr_id        NUMBER(19) NOT NULL REFERENCES pnr,
  passenger_no  NUMBER(2) NOT NULL,
  segment_no    NUMBER(1) NOT NULL,
  kind          VARCHAR2(4) NOT NULL CHECK (kind IN ('BAG', 'SEAT')),
  kg            NUMBER(2),
  flight_id     NUMBER(19),                                                                                 -- 자리는 그 편에만 있다. 수하물은 편을 바꿔도 손님을 따라가므로 적지 않는다
  seat_no       VARCHAR2(3),
  amount        NUMBER(10) NOT NULL CHECK (amount > 0),
  status        VARCHAR2(8) NOT NULL CHECK (status IN ('PENDING', 'ISSUED', 'RETURNED', 'FAILED')),         -- 결제 중, 나옴, 돌려줌, 결제 안 됨
  payment_id    NUMBER(19) NOT NULL,
  issued_at     TIMESTAMP(0),
  returned_at   TIMESTAMP(0),
  CONSTRAINT extra_kind_ck CHECK (
    (kind = 'BAG' AND kg > 0 AND flight_id IS NULL AND seat_no IS NULL) OR (kind = 'SEAT' AND kg IS NULL AND flight_id IS NOT NULL AND seat_no IS NOT NULL))
);
CREATE INDEX extra_pnr_ix ON extra (pnr_id);
-- 한 편의 한 자리는 한 명에게만 판다. 결제 결과를 기다리는 동안에도 잡아 둔다.
CREATE UNIQUE INDEX extra_seat_ux ON extra (CASE WHEN status IN ('PENDING', 'ISSUED') THEN flight_id END, CASE WHEN status IN ('PENDING', 'ISSUED') THEN seat_no END);

-- 결제와 판매 기록에 부가서비스를 더한다. 이름 없이 만든 제약이라 조건을 보고 찾는다.
-- 지금까지의 줄은 더 좁은 조건을 지켰으므로 다시 읽어 확인하지 않는다(NOVALIDATE). 줄이 많아도 표를 오래 잠그지 않는다.
BEGIN
  FOR c IN (SELECT table_name, constraint_name FROM user_constraints
             WHERE (table_name = 'PAYMENT' AND search_condition_vc LIKE 'purpose IN (%') OR (table_name = 'SALES_ENTRY' AND search_condition_vc LIKE 'kind IN (%')) LOOP
    EXECUTE IMMEDIATE 'ALTER TABLE ' || c.table_name || ' DROP CONSTRAINT ' || c.constraint_name;
  END LOOP;
END;
/
ALTER TABLE payment ADD CONSTRAINT payment_purpose_ck CHECK (purpose IN ('ISSUE', 'REISSUE', 'EXTRA', 'VOID', 'REFUND', 'UNDO')) ENABLE NOVALIDATE;
ALTER TABLE sales_entry ADD CONSTRAINT sales_entry_kind_ck CHECK (kind IN ('ISSUE', 'REISSUE', 'EXTRA', 'VOID', 'REFUND')) ENABLE NOVALIDATE;
