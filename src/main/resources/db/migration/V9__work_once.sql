-- 서버가 두 대면 새벽 정산도 같은 시각에 두 번 돈다. 상대가 아직 끝내지 않은 일은 서로 보이지 않아서, 있는지 먼저 살펴도 같은 일이 두 줄 올라간다.
-- 끝나지 않은 같은 일은 하나뿐이라고 데이터베이스가 지키게 한다. 이미 겹쳐 올라간 것은 하나만 남긴다.
ALTER SESSION SET ddl_lock_timeout = 30;

UPDATE work_queue w SET closed_at = created_at
 WHERE closed_at IS NULL AND EXISTS (SELECT 1 FROM work_queue o WHERE o.note = w.note AND o.closed_at IS NULL AND o.id < w.id);

CREATE UNIQUE INDEX work_queue_open_ux ON work_queue (CASE WHEN closed_at IS NULL THEN note END);
