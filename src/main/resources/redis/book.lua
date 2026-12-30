-- 입장한 사람이 예약을 시작한다. 들어와 있는지 보는 일과 자물쇠를 거는 일을 한 번에 한다.
-- 둘로 나누면, 보고 난 뒤 자물쇠를 걸기 전에 같은 표의 다른 예약이 끝나 버려 표 한 장으로 두 번 예약된다.
-- KEYS 1 입장한 사람  2 이 표의 자물쇠
-- ARGV 1 내 표  2 예약 키  3 자물쇠가 남는 시간(초)
if not redis.call('ZSCORE', KEYS[1], ARGV[1]) then
  return 0
end
if redis.call('SET', KEYS[2], ARGV[2], 'NX', 'EX', ARGV[3]) or redis.call('GET', KEYS[2]) == ARGV[2] then
  return 1
end
return 0
