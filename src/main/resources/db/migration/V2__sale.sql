-- 특가 한 번. 정한 시각에 열리고 정한 시각에 닫힌다.
CREATE TABLE sale (
  id           NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  name         VARCHAR2(60 CHAR) NOT NULL,
  opens_at     TIMESTAMP(0) NOT NULL,
  closes_at    TIMESTAMP(0) NOT NULL,
  admit_limit  NUMBER(5) NOT NULL,            -- 예약 화면에 동시에 들어갈 수 있는 사람 수
  CONSTRAINT sale_period_ck CHECK (closes_at > opens_at),
  CONSTRAINT sale_admit_ck CHECK (admit_limit > 0)
);

-- 그 특가에서 파는 좌석 묶음(편과 등급)
CREATE TABLE sale_item (
  sale_id        NUMBER(19) NOT NULL REFERENCES sale,
  flight_id      NUMBER(19) NOT NULL,
  booking_class  CHAR(1) NOT NULL,
  CONSTRAINT sale_item_pk PRIMARY KEY (sale_id, flight_id, booking_class),
  CONSTRAINT sale_item_inventory_fk FOREIGN KEY (flight_id, booking_class) REFERENCES inventory
);
CREATE INDEX sale_item_inventory_ix ON sale_item (flight_id, booking_class);
