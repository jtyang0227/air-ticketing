-- 최저가 달력은 이제 검색 진열대에서 고른다. 요약 표를 읽던 서버가 하나도 남지 않은 다음 버전에서 지운다.
ALTER SESSION SET ddl_lock_timeout = 30;
DROP TABLE lowest_fare;
