-- 홈페이지 공지. 직원이 쓰고, 정한 때에 저절로 보이고 저절로 내려간다.
CREATE TABLE news (
  id         NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  kind       VARCHAR2(6) NOT NULL CHECK (kind IN ('FLIGHT', 'FARE', 'SALE', 'GUIDE')),   -- 운항, 운임, 특가, 안내
  title      VARCHAR2(60 CHAR) NOT NULL,
  body       VARCHAR2(1000 CHAR) NOT NULL,
  starts_at  TIMESTAMP(0) NOT NULL,
  ends_at    TIMESTAMP(0),                                                               -- 비어 있으면 내릴 때까지 보인다
  pinned     NUMBER(1) DEFAULT 0 NOT NULL CHECK (pinned IN (0, 1)),                      -- 목록의 맨 위에 둔다
  version    NUMBER(9) DEFAULT 1 NOT NULL,                                               -- 두 직원이 함께 고칠 때 먼저 고친 글을 덮어쓰지 않게 한다
  CONSTRAINT news_period_ck CHECK (ends_at > starts_at)
);
