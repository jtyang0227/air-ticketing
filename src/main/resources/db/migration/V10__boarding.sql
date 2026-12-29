-- 탑승 수속과 탑승. 새 표 하나만 더하고 손님이 쓰던 표는 고치지 않는다. 외래 키가 가리키는 coupon만 표를 만드는 순간 잠근다.
ALTER SESSION SET ddl_lock_timeout = 30;

-- 수속한 손님의 자리. 쿠폰이 CKIN, LFTD, FLWN일 때만 줄이 있고, 수속을 취소하거나 타지 않고 비행기가 떠나면 지운다.
CREATE TABLE boarding (
  ticket_no      CHAR(13) NOT NULL,
  coupon_no      NUMBER(1) NOT NULL,
  flight_id      NUMBER(19) NOT NULL,                 -- 쿠폰에도 있지만, 한 편 안에서 자리와 순번이 겹치지 않게 지키려고 함께 적는다
  seat_no        VARCHAR2(3) NOT NULL,
  sequence_no    NUMBER(4) NOT NULL,                  -- 이 편에서 몇 번째로 수속했는지. 탑승권에 찍힌다
  checked_in_at  TIMESTAMP(0) NOT NULL,
  boarded_at     TIMESTAMP(0),
  departed       NUMBER(1) DEFAULT 0 NOT NULL CHECK (departed IN (0, 1)),
  CONSTRAINT boarding_pk PRIMARY KEY (ticket_no, coupon_no),
  CONSTRAINT boarding_coupon_fk FOREIGN KEY (ticket_no, coupon_no) REFERENCES coupon,
  CONSTRAINT boarding_seat_uk UNIQUE (flight_id, seat_no),
  CONSTRAINT boarding_sequence_uk UNIQUE (flight_id, sequence_no)
);
-- 떠난 뒤에 마무리할 편만 들어 있는 작은 인덱스
CREATE INDEX boarding_open_ix ON boarding (CASE WHEN departed = 0 THEN flight_id END);
