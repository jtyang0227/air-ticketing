-- 시각은 모두 한국 시간이다. 지금은 국내선만 다룬다.
CREATE TABLE flight (
  id             NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  flight_no      VARCHAR2(6)  NOT NULL,
  origin         CHAR(3)      NOT NULL,
  destination    CHAR(3)      NOT NULL,
  departure_at   TIMESTAMP(0) NOT NULL,
  arrival_at     TIMESTAMP(0) NOT NULL,
  CONSTRAINT flight_uk UNIQUE (flight_no, departure_at),
  CONSTRAINT flight_time_ck CHECK (arrival_at > departure_at)
);
CREATE INDEX flight_search_ix ON flight (origin, destination, departure_at);

-- 등급(booking class) 글자마다 팔 수 있는 좌석이 따로 있다.
CREATE TABLE inventory (
  flight_id      NUMBER(19)  NOT NULL REFERENCES flight (id),
  booking_class  CHAR(1)     NOT NULL,
  capacity       NUMBER(4)   NOT NULL,
  available      NUMBER(4)   NOT NULL,
  CONSTRAINT inventory_pk PRIMARY KEY (flight_id, booking_class),
  CONSTRAINT inventory_available_ck CHECK (available BETWEEN 0 AND capacity)
);

CREATE TABLE pnr (
  id                NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  locator           CHAR(6)       NOT NULL,
  status            VARCHAR2(10)  NOT NULL,
  contact_phone     VARCHAR2(20)  NOT NULL,
  ticketing_option  VARCHAR2(16)  NOT NULL,
  ticketing_limit   TIMESTAMP(0)  NOT NULL,
  created_at        TIMESTAMP(3)  NOT NULL,
  cancelled_at      TIMESTAMP(3),
  CONSTRAINT pnr_locator_uk UNIQUE (locator),
  CONSTRAINT pnr_status_ck CHECK (status IN ('HELD', 'CANCELLED')),
  CONSTRAINT pnr_option_ck CHECK (ticketing_option IN ('DELAY_TO_CANCEL', 'DELAY_TO_QUEUE', 'CONFIRM'))
);

CREATE TABLE passenger (
  pnr_id               NUMBER(19)   NOT NULL REFERENCES pnr (id),
  passenger_no         NUMBER(2)    NOT NULL,
  type                 VARCHAR2(12) NOT NULL,
  last_name            VARCHAR2(40) NOT NULL,
  first_name           VARCHAR2(40) NOT NULL,
  associated_adult_no  NUMBER(2),
  CONSTRAINT passenger_pk PRIMARY KEY (pnr_id, passenger_no),
  CONSTRAINT passenger_type_ck CHECK (type IN ('ADULT', 'CHILD', 'HELD_INFANT')),
  CONSTRAINT passenger_infant_ck CHECK (
    (type = 'HELD_INFANT' AND associated_adult_no IS NOT NULL) OR
    (type <> 'HELD_INFANT' AND associated_adult_no IS NULL)),
  CONSTRAINT passenger_adult_fk FOREIGN KEY (pnr_id, associated_adult_no) REFERENCES passenger (pnr_id, passenger_no)
);

-- 어른 한 명이 유아 한 명만 안는다. Oracle은 열이 하나라도 채워져 있으면 빈 값끼리도 같은 값으로 보므로,
-- 유아가 아닌 줄은 두 열을 모두 비워 인덱스에서 뺀다.
CREATE UNIQUE INDEX passenger_infant_ux ON passenger (
  CASE WHEN associated_adult_no IS NOT NULL THEN pnr_id END, associated_adult_no);

CREATE TABLE pnr_segment (
  pnr_id         NUMBER(19) NOT NULL REFERENCES pnr (id),
  segment_no     NUMBER(2)  NOT NULL,
  flight_id      NUMBER(19) NOT NULL,
  booking_class  CHAR(1)    NOT NULL,
  seats          NUMBER(2)  NOT NULL,
  CONSTRAINT pnr_segment_pk PRIMARY KEY (pnr_id, segment_no),
  CONSTRAINT pnr_segment_inventory_fk FOREIGN KEY (flight_id, booking_class) REFERENCES inventory (flight_id, booking_class)
);
CREATE INDEX pnr_segment_inventory_ix ON pnr_segment (flight_id, booking_class);
