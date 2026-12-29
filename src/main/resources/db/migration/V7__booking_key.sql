-- 손님 화면이 예약을 부탁할 때 함께 보내는 키. 답을 받지 못해 같은 키로 다시 부탁하면 처음 잡은 예약을 돌려준다.
-- 서버를 한 대씩 바꾸는 동안에는 이 칸을 모르는 옛 서버도 예약을 넣으므로, 비워 둘 수 있는 칸으로 더한다.
ALTER TABLE pnr ADD idempotency_key VARCHAR2(64);
ALTER TABLE pnr ADD CONSTRAINT pnr_idempotency_key_uq UNIQUE (idempotency_key);
