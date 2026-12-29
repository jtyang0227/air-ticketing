-- AIR 에이전트. VECTOR는 Oracle 23ai부터 있는 자료형이고, 나머지 표는 이보다 오래된 버전에서도 쓸 수 있다.

-- 에이전트의 기억. SPEC은 knowledge 폴더의 규칙 노트이고, LEARNED는 쓰면서 배워 사람이 승인한 것이다.
CREATE TABLE memory_note (
  id          VARCHAR2(12) PRIMARY KEY,
  kind        VARCHAR2(7) NOT NULL CHECK (kind IN ('SPEC', 'LEARNED')),
  title       VARCHAR2(200 CHAR) NOT NULL,
  body        VARCHAR2(1000 CHAR) NOT NULL,       -- 에이전트가 읽는 글: 뜻과 우리 항공사의 규칙
  source      VARCHAR2(300 CHAR) NOT NULL,        -- 어디서 배웠는지
  embedding   VECTOR(768, FLOAT32),               -- 글의 뜻을 숫자로 바꾼 것. 비어 있으면 낱말로만 찾는다
  created_at  TIMESTAMP(0) NOT NULL
);

-- 기억에 마땅한 규칙이 없던 질문. 다음에 무엇을 배워야 하는지 알려 준다. 사람이 답을 적어 승인하면 memory_note에 더한다.
CREATE TABLE memory_gap (
  id           NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  question     VARCHAR2(300 CHAR) NOT NULL UNIQUE,
  asked        NUMBER(6) DEFAULT 1 NOT NULL,
  status       VARCHAR2(8) DEFAULT 'OPEN' NOT NULL CHECK (status IN ('OPEN', 'LEARNED', 'REJECTED')),
  asked_at     TIMESTAMP(0) NOT NULL
);

-- 에이전트가 제안한 일. 사람이 화면에서 확인 표를 써야 실행되고, 표는 5분 동안 한 번만 쓸 수 있다.
CREATE TABLE agent_proposal (
  id             NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  conversation   VARCHAR2(36) NOT NULL,
  action         VARCHAR2(7) NOT NULL CHECK (action IN ('ISSUE', 'CANCEL', 'VOID', 'REFUND', 'REISSUE')),
  pnr_id         NUMBER(19) NOT NULL REFERENCES pnr,
  segment_no     NUMBER(2),
  flight_id      NUMBER(19),
  booking_class  CHAR(1),
  amount         NUMBER(12) NOT NULL,             -- 제안할 때 손님에게 알린 금액. 실행할 때 다르면 멈춘다
  token_hash     CHAR(64) NOT NULL,               -- 확인 표는 화면에만 주고 여기에는 해시만 남긴다
  created_at     TIMESTAMP(0) NOT NULL,
  expires_at     TIMESTAMP(0) NOT NULL,
  used_at        TIMESTAMP(0)
);
CREATE INDEX agent_proposal_pnr_ix ON agent_proposal (pnr_id);

-- 에이전트가 무엇을 불러 무엇을 봤는지. 답이 틀렸을 때 까닭을 찾는 데 쓴다.
CREATE TABLE agent_step (
  id            NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  conversation  VARCHAR2(36) NOT NULL,
  tool          VARCHAR2(30) NOT NULL,
  arguments     VARCHAR2(1000 CHAR) NOT NULL,
  outcome       VARCHAR2(2000 CHAR) NOT NULL,
  millis        NUMBER(9) NOT NULL,
  created_at    TIMESTAMP(0) NOT NULL
);
CREATE INDEX agent_step_conversation_ix ON agent_step (conversation, id);
