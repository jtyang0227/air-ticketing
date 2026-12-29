-- 대기열 한 걸음. 줄서기, 순서 보기, 입장을 한 번에 처리하므로 서버가 여러 대여도 순서가 꼬이지 않는다.
-- KEYS 1 번호표 기계  2 기다리는 사람(번호순)  3 마지막으로 소식을 들은 시각  4 입장한 사람(나갈 시각순)
-- ARGV 1 내 표  2 동시에 입장할 수 있는 사람 수  3 머무는 시간(ms)  4 떠난 것으로 보는 시간(ms)  5 새로 줄서기면 1
local token, limit, stay, gone, entering = ARGV[1], tonumber(ARGV[2]), tonumber(ARGV[3]), tonumber(ARGV[4]), ARGV[5]
local time = redis.call('TIME')
local now = time[1] * 1000 + math.floor(time[2] / 1000)

-- 시간이 다 된 사람은 내보내고, 창을 닫고 떠난 사람은 줄에서 뺀다.
redis.call('ZREMRANGEBYSCORE', KEYS[4], '-inf', now)
for _, left in ipairs(redis.call('ZRANGEBYSCORE', KEYS[3], '-inf', now - gone, 'LIMIT', 0, 100)) do
  redis.call('ZREM', KEYS[2], left)
  redis.call('ZREM', KEYS[3], left)
end

local out = redis.call('ZSCORE', KEYS[4], token)
if out then
  return {'READY', out - now}
end

if entering == '1' then
  redis.call('ZADD', KEYS[2], 'NX', redis.call('INCR', KEYS[1]), token)
elseif not redis.call('ZSCORE', KEYS[2], token) then
  return {'GONE', 0}
end
redis.call('ZADD', KEYS[3], now, token)

local ahead = redis.call('ZRANK', KEYS[2], token)
local result
if ahead < limit - redis.call('ZCARD', KEYS[4]) then
  redis.call('ZREM', KEYS[2], token)
  redis.call('ZREM', KEYS[3], token)
  redis.call('ZADD', KEYS[4], now + stay, token)
  result = {'READY', stay}
else
  result = {'WAITING', ahead}
end
for i = 1, 4 do
  redis.call('EXPIRE', KEYS[i], 172800)
end
return result
