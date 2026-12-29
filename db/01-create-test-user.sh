#!/bin/bash
# 시험은 실행용 데이터와 섞이지 않게 따로 만든 AIR_TEST 사용자로 돌린다.
sqlplus -s / as sysdba <<SQL
ALTER SESSION SET CONTAINER=FREEPDB1;
CREATE USER air_test IDENTIFIED BY air_local QUOTA UNLIMITED ON users;
GRANT CONNECT, RESOURCE, CREATE VIEW TO air_test;
SQL
