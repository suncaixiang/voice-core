-- WebSocket 握手完成后登记一条连接，判断账号是否从离线变为在线。
-- KEYS[1..4] 是全站用户截止时间索引、该用户的连接集合、单条连接详情、账号当前登录索引。
-- KEYS[5..6] 是最近上线排序集合和生成上线序号的计数器。
-- ARGV[1..5] 依次是用户号、登录编号、服务实例编号、连接有效期（毫秒）、连接编号。
-- 成功返回 OK|连接截止毫秒|BECAME_ONLINE 或 OK|连接截止毫秒|0。登录已变化则返回 REJECT。

-- @include shared/clock.lua
local usersKey = KEYS[1]
local connectionsKey = KEYS[2]
local connKey = KEYS[3]
local accountKey = KEYS[4]
local userId = ARGV[1]
local sessionId = ARGV[2]
local instanceId = ARGV[3]
local ttlMs = math.floor(tonumber(ARGV[4]))
local connectionId = ARGV[5]

-- 握手鉴权到实际登记之间可能发生退出或顶号，旧登录不能重新登记为在线。
local current = redis.call('GET', accountKey)
if current ~= sessionId then
  return 'REJECT'
end

local nowMs = now_ms()
-- 分数是连接截止时间。上界前的左括号表示不含当前毫秒，恰好到这一毫秒的连接仍有效。
-- 先剔除过期连接再计数，才能区分重新上线和同一账号新增连接。
redis.call('ZREMRANGEBYSCORE', connectionsKey, '-inf', '(' .. nstr(nowMs))
local before = redis.call('ZCARD', connectionsKey)
local expireAt = nowMs + ttlMs
-- 集合按连接编号记录各自的截止时间，详情记录连接所属用户、登录和服务实例，两者均自动过期。
redis.call('ZADD', connectionsKey, expireAt, connectionId)
redis.call('PEXPIRE', connectionsKey, math.max(1, ttlMs))
redis.call('HSET', connKey, 'userId', userId, 'sessionId', sessionId, 'instanceId', instanceId)
redis.call('PEXPIRE', connKey, math.max(1, ttlMs))
-- -1 表示集合末尾。WITHSCORES 同时返回连接编号和分数，第 2 项是所有连接中最晚的截止时间。
local maxScore = redis.call('ZRANGE', connectionsKey, -1, -1, 'WITHSCORES')
redis.call('ZADD', usersKey, maxScore[2], userId)
-- 同账号多条连接只占一个位置。全部连接过期后重新上线才移到最前面。
if before == 0 or not redis.call('ZSCORE', KEYS[5], userId) then
  -- 只给新上线或缺少排序记录的账号分配递增序号，重叠连接沿用原来的位置。
  redis.call('ZADD', KEYS[5], redis.call('INCR', KEYS[6]), userId)
end
-- 只有原来没有有效连接时，Java 才需要更新最近上线时间。
if before == 0 then
  return 'OK|' .. nstr(expireAt) .. '|BECAME_ONLINE'
end
return 'OK|' .. nstr(expireAt) .. '|0'
