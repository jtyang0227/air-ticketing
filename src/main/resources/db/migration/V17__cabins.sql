-- 비행기의 좌석 배치. 같은 기종이라도 좌석 수가 다르면 줄과 비상구가 달라서, 기종이 아니라 배치마다 하나씩 적는다.
-- 줄 수와 비상구, 빠진 자리는 항공사들이 공개한 같은 기종의 좌석표를 따랐다(docs/좌석표.md). 자리 글자는 A부터 F까지로 맞췄다.
ALTER SESSION SET ddl_lock_timeout = 30;

CREATE TABLE cabin (
  code      VARCHAR2(8) PRIMARY KEY,
  aircraft  VARCHAR2(20 CHAR) NOT NULL,   -- 손님에게 보여 주는 기종
  front     VARCHAR2(30 CHAR) NOT NULL,   -- 첫 줄 앞에 있는 것
  rear      VARCHAR2(30 CHAR) NOT NULL    -- 마지막 줄 뒤에 있는 것
);

-- 모양이 같은 줄들을 하나로 묶어 앞에서부터 적는다. 빠진 줄 번호는 그 비행기에 없는 줄이다.
CREATE TABLE cabin_rows (
  cabin      VARCHAR2(8) NOT NULL REFERENCES cabin,
  first_row  NUMBER(2) NOT NULL,
  last_row   NUMBER(2) NOT NULL,
  seats      VARCHAR2(7) NOT NULL CHECK (REGEXP_LIKE(seats, '^[A-F.]+ [A-F.]+$')),   -- 왼쪽 창가부터. 빈칸은 통로, 점은 좌석이 없는 곳이다
  kind       VARCHAR2(9) NOT NULL CHECK (kind IN ('WIDE', 'NEAR_DOOR', 'EXIT', 'PLAIN')),   -- 넓은 자리, 타는 문에서 가까운 자리, 비상구 옆, 나머지
  fixed      VARCHAR2(6),                 -- 등받이가 젖혀지지 않는 자리
  no_window  VARCHAR2(2),                 -- 창이 없는 창가 자리
  PRIMARY KEY (cabin, first_row),
  CHECK (last_row >= first_row)
);

INSERT INTO cabin VALUES ('738-189', '737-800', '타는 문, 화장실, 주방', '화장실, 주방');
INSERT INTO cabin_rows VALUES ('738-189',  1,  1, 'ABC ...', 'NEAR_DOOR', NULL, NULL);
INSERT INTO cabin_rows VALUES ('738-189',  2,  3, 'ABC DEF', 'NEAR_DOOR', NULL, NULL);
INSERT INTO cabin_rows VALUES ('738-189',  4, 13, 'ABC DEF', 'PLAIN', NULL, NULL);
INSERT INTO cabin_rows VALUES ('738-189', 14, 14, 'ABC DEF', 'PLAIN', 'ABCDEF', NULL);
INSERT INTO cabin_rows VALUES ('738-189', 15, 15, 'ABC DEF', 'EXIT', 'ABCDEF', NULL);
INSERT INTO cabin_rows VALUES ('738-189', 16, 16, 'ABC DEF', 'EXIT', NULL, NULL);
INSERT INTO cabin_rows VALUES ('738-189', 17, 32, 'ABC DEF', 'PLAIN', NULL, NULL);

INSERT INTO cabin VALUES ('738-174', '737-800', '타는 문, 화장실, 주방', '화장실, 주방');
INSERT INTO cabin_rows VALUES ('738-174',  1,  3, 'AC DF', 'WIDE', NULL, NULL);
INSERT INTO cabin_rows VALUES ('738-174',  6,  8, 'ABC DEF', 'NEAR_DOOR', NULL, NULL);
INSERT INTO cabin_rows VALUES ('738-174',  9, 13, 'ABC DEF', 'PLAIN', NULL, NULL);
INSERT INTO cabin_rows VALUES ('738-174', 14, 14, 'ABC DEF', 'PLAIN', 'ABCDEF', NULL);
INSERT INTO cabin_rows VALUES ('738-174', 15, 15, 'ABC DEF', 'EXIT', 'ABCDEF', NULL);
INSERT INTO cabin_rows VALUES ('738-174', 16, 16, 'ABC DEF', 'EXIT', NULL, NULL);
INSERT INTO cabin_rows VALUES ('738-174', 17, 32, 'ABC DEF', 'PLAIN', NULL, NULL);

INSERT INTO cabin VALUES ('32Q-194', 'A321neo', '타는 문, 화장실, 주방', '화장실, 주방');
INSERT INTO cabin_rows VALUES ('32Q-194',  1,  2, 'AC DF', 'WIDE', NULL, NULL);
INSERT INTO cabin_rows VALUES ('32Q-194',  5,  7, 'ABC DEF', 'NEAR_DOOR', NULL, NULL);
INSERT INTO cabin_rows VALUES ('32Q-194',  8,  9, 'ABC DEF', 'PLAIN', NULL, NULL);
INSERT INTO cabin_rows VALUES ('32Q-194', 10, 10, '.BC DE.', 'PLAIN', 'BCDE', NULL);
INSERT INTO cabin_rows VALUES ('32Q-194', 11, 11, '... DEF', 'EXIT', NULL, NULL);
INSERT INTO cabin_rows VALUES ('32Q-194', 12, 16, 'ABC DEF', 'PLAIN', NULL, NULL);
INSERT INTO cabin_rows VALUES ('32Q-194', 17, 17, 'ABC DEF', 'PLAIN', NULL, 'A');
INSERT INTO cabin_rows VALUES ('32Q-194', 18, 22, 'ABC DEF', 'PLAIN', NULL, NULL);
INSERT INTO cabin_rows VALUES ('32Q-194', 23, 23, 'ABC DE.', 'PLAIN', 'ABCDE', NULL);
INSERT INTO cabin_rows VALUES ('32Q-194', 24, 24, '... DEF', 'EXIT', NULL, 'F');
INSERT INTO cabin_rows VALUES ('32Q-194', 25, 36, 'ABC DEF', 'PLAIN', NULL, NULL);
INSERT INTO cabin_rows VALUES ('32Q-194', 37, 37, 'ABC ...', 'PLAIN', NULL, NULL);

-- 프로펠러 비행기는 뒷문으로 타고 내려서, 먼저 내리는 자리가 맨 뒤다.
INSERT INTO cabin VALUES ('AT7-70', 'ATR 72-600', '짐칸', '타는 문, 화장실');
INSERT INTO cabin_rows VALUES ('AT7-70',  1,  1, 'AC DF', 'EXIT', NULL, NULL);
INSERT INTO cabin_rows VALUES ('AT7-70',  2, 15, 'AC DF', 'PLAIN', NULL, NULL);
INSERT INTO cabin_rows VALUES ('AT7-70', 16, 16, 'AC DF', 'NEAR_DOOR', NULL, NULL);
INSERT INTO cabin_rows VALUES ('AT7-70', 17, 17, 'AC DF', 'NEAR_DOOR', 'DF', NULL);
INSERT INTO cabin_rows VALUES ('AT7-70', 18, 18, 'AC ..', 'NEAR_DOOR', 'AC', NULL);

-- 배치를 나누기 전에 만든 편의 비행기. 이미 손님이 자리를 고른 편이라 좌석표를 바꾸지 않는다.
INSERT INTO cabin VALUES ('OLD-94', '작은 제트기', '타는 문, 주방', '화장실');
INSERT INTO cabin_rows VALUES ('OLD-94',  1,  3, 'ABC DEF', 'NEAR_DOOR', NULL, NULL);
INSERT INTO cabin_rows VALUES ('OLD-94',  4,  7, 'ABC DEF', 'PLAIN', NULL, NULL);
INSERT INTO cabin_rows VALUES ('OLD-94',  8,  8, 'ABC DEF', 'EXIT', NULL, NULL);
INSERT INTO cabin_rows VALUES ('OLD-94',  9, 15, 'ABC DEF', 'PLAIN', NULL, NULL);
INSERT INTO cabin_rows VALUES ('OLD-94', 16, 16, 'ABC D..', 'PLAIN', NULL, NULL);

-- 기본값이 있어서, 서버를 한 대씩 바꾸는 동안 옛 서버가 만드는 편도 옛 비행기로 들어온다.
ALTER TABLE flight ADD cabin VARCHAR2(8) DEFAULT 'OLD-94' NOT NULL REFERENCES cabin;
