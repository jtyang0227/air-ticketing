-- 직원. 한 사람이 계정 하나를 쓴다. 비밀번호는 되돌릴 수 없게 바꿔(BCrypt) 적는다.
CREATE TABLE staff (
  id            NUMBER(10) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  login_id      VARCHAR2(20) NOT NULL UNIQUE,
  name          VARCHAR2(20 CHAR) NOT NULL,
  password      VARCHAR2(100) NOT NULL,
  tries         NUMBER(2) DEFAULT 0 NOT NULL,   -- 이어서 틀린 횟수
  locked_until  TIMESTAMP(0)                    -- 다섯 번을 이어서 틀렸을 때, 이때까지는 비밀번호가 맞아도 들어오지 못한다
);

-- 맡은 일. 한 사람이 여러 일을 맡을 수 있다.
CREATE TABLE staff_duty (
  staff_id  NUMBER(10) NOT NULL REFERENCES staff,
  duty      VARCHAR2(10) NOT NULL CHECK (duty IN ('COUNSEL', 'FLIGHT', 'SALES', 'MONEY', 'SYSTEM', 'PRIVACY')),
  PRIMARY KEY (staff_id, duty)
);

-- 로그인한 직원의 세션. 서버를 한 대씩 바꿔도 이어지게 서버의 메모리가 아니라 여기에 둔다. 모양은 Spring Session이 정한 대로다.
-- Redis에 두지 않은 것은, 특가의 줄을 맡은 Redis가 멈춘 날에도 직원은 일해야 하기 때문이다.
CREATE TABLE staff_session (
  primary_id             CHAR(36) NOT NULL PRIMARY KEY,
  session_id             CHAR(36) NOT NULL UNIQUE,
  creation_time          NUMBER(19) NOT NULL,
  last_access_time       NUMBER(19) NOT NULL,
  max_inactive_interval  NUMBER(10) NOT NULL,
  expiry_time            NUMBER(19) NOT NULL,
  principal_name         VARCHAR2(100 CHAR)
);
CREATE INDEX staff_session_expiry_ix ON staff_session (expiry_time);
CREATE INDEX staff_session_name_ix ON staff_session (principal_name);

CREATE TABLE staff_session_attributes (
  session_primary_id  CHAR(36) NOT NULL REFERENCES staff_session ON DELETE CASCADE,
  attribute_name      VARCHAR2(200 CHAR) NOT NULL,
  attribute_bytes     BLOB NOT NULL,
  PRIMARY KEY (session_primary_id, attribute_name)
);

-- 누가 언제 어디서 누구의 개인정보를 보았는지. 넣은 줄은 2년 동안 누구도 고치거나 지우지 못한다(Oracle의 IMMUTABLE 표).
-- 접속기록은 1년, 손님이 5만 명을 넘으면 2년 이상 두어야 한다(개인정보의 안전성 확보조치 기준 제8조). 항공사라면 2년이다.
CREATE IMMUTABLE TABLE privacy_log (
  happened_at  TIMESTAMP(0) NOT NULL,
  staff_id     NUMBER(10) NOT NULL,
  ip           VARCHAR2(45) NOT NULL,
  work         VARCHAR2(10) NOT NULL CHECK (work IN ('FIND', 'OPEN', 'PASSENGERS', 'GATE')),
  target       VARCHAR2(400 CHAR) NOT NULL,   -- 예약번호들이나 편
  people       NUMBER(4) NOT NULL             -- 이름이 나온 손님의 수
) NO DROP UNTIL 0 DAYS IDLE NO DELETE UNTIL 730 DAYS AFTER INSERT;
CREATE INDEX privacy_log_at_ix ON privacy_log (happened_at, staff_id);
