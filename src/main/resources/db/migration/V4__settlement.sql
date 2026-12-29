-- 하루 정산이 그날 줄만 읽도록, 필요한 열을 모두 담은 인덱스. 까닭과 앞뒤 비교는 docs/느린-쿼리.md에 있다.
CREATE INDEX payment_finished_ix ON payment (finished_at, status, type, amount, id);
CREATE INDEX pg_transaction_done_ix ON pg_transaction (done_at, type, amount, order_no);

-- 최저가 달력. 항공편과 좌석을 날마다 다시 훑지 않도록 몇 분에 한 번 모아 둔다. 조금 전 값이므로 예약할 때는 다시 매긴다.
CREATE TABLE lowest_fare (
  origin          CHAR(3) NOT NULL,
  destination     CHAR(3) NOT NULL,
  departure_date  DATE NOT NULL,
  booking_class   CHAR(1) NOT NULL,
  amount          NUMBER(10) NOT NULL,        -- 좌석이 남은 편 가운데 가장 싼 어른 운임
  seats           NUMBER(6) NOT NULL,         -- 그 등급에 남은 좌석을 모두 더한 수
  updated_at      TIMESTAMP(0) NOT NULL,
  CONSTRAINT lowest_fare_pk PRIMARY KEY (origin, destination, departure_date, booking_class)
) ORGANIZATION INDEX;
