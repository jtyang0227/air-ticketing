-- 예약마다 판 금액과 받은 돈을 맞출 때도 그날 줄만 읽도록 pnr_id를 인덱스에 더한다.
DROP INDEX payment_finished_ix;
CREATE INDEX payment_finished_ix ON payment (finished_at, status, type, amount, pnr_id, id);
DROP INDEX sales_entry_date_ix;
CREATE INDEX sales_entry_date_ix ON sales_entry (business_date, pnr_id, kind, amount);
