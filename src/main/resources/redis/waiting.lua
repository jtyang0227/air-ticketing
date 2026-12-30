-- 지금 줄 서서 기다리는 사람의 수. 창을 닫고 떠난 사람은 다른 손님이 줄을 움직일 때에야 지워지므로, 요즘 소식을 들은 사람까지만 센다.
-- KEYS 1 기다리는 사람  2 마지막으로 소식을 들은 시각
-- ARGV 1 떠난 것으로 보는 시간(ms)
local since = redis.call('TIME')[1] * 1000 - ARGV[1]
return math.min(redis.call('ZCARD', KEYS[1]), redis.call('ZCOUNT', KEYS[2], since, '+inf'))
