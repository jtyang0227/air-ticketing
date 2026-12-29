-- Oracle은 관리 시간(평일은 밤 10시부터)에 많이 쓰인 쿼리를 골라 더 나은 방법을 찾아본다. 한 시간까지 걸리고, 그동안 CPU 하나를 다 쓴다.
-- 이 컨테이너의 시계는 UTC라서 그 밤 10시가 한국 시간으로 아침 7시다. 여기서는 그 결과를 쓰지 않고 재는 값만 흔들리므로 끈다.
-- 통계를 모으는 작업은 쿼리에 필요해서 그대로 둔다.
EXEC DBMS_AUTO_TASK_ADMIN.DISABLE('sql tuning advisor', NULL, NULL)
ALTER SESSION SET CONTAINER = FREEPDB1;
EXEC DBMS_AUTO_TASK_ADMIN.DISABLE('sql tuning advisor', NULL, NULL)
