-- 느린 쿼리를 재기 위한 1년 치 연습 데이터. air_load 사용자에만 넣는다(실행 방법은 docs/느린-쿼리.md).
-- 항공편 하루 300편, 예약 190만 건, 결제 약 209만 건. 이름은 우리나라 성씨 비율을 흉내 냈다.
set feedback on timing off
whenever sqlerror exit failure

begin
  if user <> 'AIR_LOAD' then
    raise_application_error(-20000, 'air_load 사용자에서만 실행합니다.');
  end if;
  for t in (select column_value as name from table(sys.odcivarchar2list('SALES_ENTRY', 'PG_TRANSACTION', 'PAYMENT', 'PASSENGER', 'PNR_SEGMENT', 'PNR', 'INVENTORY', 'FLIGHT'))) loop
    execute immediate 'truncate table ' || t.name || ' cascade';
  end loop;
  for i in (select index_name from user_indexes where uniqueness = 'NONUNIQUE' and index_type <> 'IOT - TOP') loop
    execute immediate 'alter index "' || i.index_name || '" unusable';
  end loop;
end;
/
alter session set skip_unusable_indexes = true;

insert /*+ append */ into flight (flight_no, origin, destination, departure_at, arrival_at)
select 'ZX' || lpad(f.no, 3, '0'), r.a, r.b, cast(d.day + (360 + mod(f.no * 7, 960)) / 1440 as timestamp(0)),
       cast(d.day + (430 + mod(f.no * 7, 960)) / 1440 as timestamp(0))
  from (select trunc(sysdate) - 335 + level as day from dual connect by level <= 365) d
 cross join (select level as no from dual connect by level <= 300) f
  join (select rownum - 1 as no, a, b from (
          select a.c as a, b.c as b from
            (select column_value as c from table(sys.odcivarchar2list('GMP','CJU','PUS','ICN','TAE'))) a,
            (select column_value as c from table(sys.odcivarchar2list('GMP','CJU','PUS','ICN','TAE'))) b
           where a.c <> b.c order by a.c, b.c)) r on r.no = mod(f.no, 20);
commit;

insert /*+ append */ into inventory (flight_id, booking_class, capacity, available, amount)
select f.id, c.cls, c.cap, mod(ora_hash(f.id || c.cls), c.cap + 1), c.amount + mod(ora_hash(f.id), 20) * 1000
  from flight f cross join (select 'Y' cls, 60 cap, 80000 amount from dual union all select 'M', 90, 55000 from dual
                            union all select 'K', 30, 19000 from dual) c;
commit;

-- 예약 190만 건. 만든 시각을 1년에 고르게 흩는다.
insert /*+ append */ into pnr (locator, status, contact_phone, ticketing_option, ticketing_limit, created_at)
select lpad(to_char(rownum, 'FMXXXXXX'), 6, '0'), case when mod(rownum, 10) = 0 then 'CANCELLED' else 'TICKETED' end,
       '010-0000-0000', 'DELAY_TO_CANCEL', cast(t as timestamp(0)), cast(t as timestamp(3))
  from (select trunc(sysdate) - 365 + rownum * 365 / 1900000 as t
          from (select 1 from dual connect by level <= 1900) cross join (select 1 from dual connect by level <= 1000));
commit;

insert /*+ append */ into pnr_segment (pnr_id, segment_no, flight_id, booking_class, seats)
select p.id, 1, f.min_id + mod(p.id * 7919, f.cnt), decode(mod(p.id, 3), 0, 'Y', 1, 'M', 'K'), case when mod(p.id, 5) < 2 then 2 else 1 end
  from pnr p cross join (select min(id) min_id, count(*) cnt from flight) f;
commit;

insert /*+ append */ into passenger (pnr_id, passenger_no, type, last_name, first_name)
select p.id, n.no, 'ADULT',
       case when h < 215 then 'KIM' when h < 362 then 'LEE' when h < 446 then 'PARK' when h < 493 then 'CHOI' when h < 536 then 'JUNG'
            else 'FAMILY' || chr(65 + mod(h, 26)) || chr(65 + mod(trunc(h / 26), 26)) end,
       'GIL' || chr(65 + mod(p.id, 26)) || chr(65 + mod(trunc(p.id / 26), 26))
  from (select id, mod(ora_hash(id), 1000) as h, case when mod(id, 5) < 2 then 2 else 1 end as cnt from pnr) p
  join (select 1 as no from dual union all select 2 from dual) n on n.no <= p.cnt;
commit;

insert /*+ append */ into payment (pnr_id, type, purpose, amount, status, card_last4, pg_no, requested_at, finished_at)
select id, 'APPROVE', 'ISSUE', 60000 + mod(id, 50) * 1000, 'DONE', '0001', 'X', created_at, created_at + interval '1' second from pnr;
commit;
insert /*+ append */ into payment (pnr_id, type, purpose, approve_id, amount, status, card_last4, pg_no, requested_at, finished_at)
select pnr_id, 'CANCEL', 'REFUND', id, amount - 11000, 'DONE', '0001', 'X', requested_at + 0.3, cast(requested_at + 0.3 as timestamp(3))
  from payment where mod(id, 10) = 0;
commit;

insert /*+ append */ into pg_transaction (pg_no, order_no, type, original_pg_no, amount, done_at)
select 'PG' || lpad(id, 14, '0'), id, type, null, amount, finished_at from payment;
commit;

insert /*+ append */ into sales_entry (pnr_id, kind, amount, business_date, created_at)
select pnr_id, decode(type, 'APPROVE', 'ISSUE', 'REFUND'), decode(type, 'APPROVE', amount, -amount), trunc(cast(finished_at as date)), finished_at
  from payment;
commit;

-- 나흘 전 하루에 어긋난 거래를 다섯 건 심는다.
delete from pg_transaction where order_no in (select id from payment where finished_at >= trunc(sysdate) - 4 and finished_at < trunc(sysdate) - 3 order by id fetch first 2 rows only);
update pg_transaction set amount = amount - 1000
 where order_no in (select id from payment where finished_at >= trunc(sysdate) - 4 and finished_at < trunc(sysdate) - 3 order by id offset 10 rows fetch first 2 rows only);
insert into pg_transaction values ('PGSTRANGE', 99999999, 'APPROVE', null, 50000, cast(trunc(sysdate) - 4 + 0.5 as timestamp(3)));
commit;

begin
  for i in (select index_name from user_indexes where status = 'UNUSABLE') loop
    execute immediate 'alter index "' || i.index_name || '" rebuild nologging';
  end loop;
  dbms_stats.gather_schema_stats(user, options => 'GATHER');
end;
/
select table_name, num_rows from user_tables where num_rows > 1000 order by num_rows desc;
