-- 处理 WebSocket 心跳。只有登录和连接都有效时才延长在线时间。
-- KEYS[1..4] 是全站用户截止时间索引、该用户的连接集合、连接详情和当前登录索引。
-- KEYS[5..7] 是上线排序集合、上线序号计数器和用户的房间会话索引。
-- ARGV[1..4] 依次是用户号、登录编号、连接编号、连接有效期（毫秒）。
-- 无效心跳返回 REJECT。成功返回 OK|连接截止毫秒|进房确认标记，标记 1 表示需要进一步检查房间。

-- @include shared/clock.lua
local usersKey = KEYS[1]
local connectionsKey = KEYS[2]
local connKey = KEYS[3]
local accountKey = KEYS[4]
local userId = ARGV[1]
local sessionId = ARGV[2]
local connectionId = ARGV[3]
local ttlMs = math.floor(tonumber(ARGV[4]))

-- 先核对连接详情。连接已被删除或归属不匹配时，迟到的心跳不能把它重新建出来。
local connection = redis.call('HMGET', connKey, 'userId', 'sessionId')
if connection[1] ~= userId or connection[2] ~= sessionId then
  return 'REJECT'
end

-- 连接详情和连接集合分别过期。集合中也必须有这条连接，且分数不能早于 Redis 当前时间。
local nowMs = now_ms()
local score = redis.call('ZSCORE', connectionsKey, connectionId)
if not score or tonumber(score) < nowMs then
  return 'REJECT'
end

-- 连接创建后可能发生顶号。即使旧连接本身还未过期，也不能替新登录续期。
local current = redis.call('GET', accountKey)
if current ~= sessionId then
  return 'REJECT'
end

-- 只延长本条连接的截止时间。顺便清掉严格早于当前毫秒的旧成员，刷新集合和连接详情的过期时间。
local expireAt = nowMs + ttlMs
redis.call('ZADD', connectionsKey, expireAt, connectionId)
redis.call('ZREMRANGEBYSCORE', connectionsKey, '-inf', '(' .. nstr(nowMs))
redis.call('PEXPIRE', connectionsKey, math.max(1, ttlMs))
redis.call('PEXPIRE', connKey, math.max(1, ttlMs))
-- 取最后一项的分数作为账号截止时间。多条连接重叠时，任意一条有效就算在线。
local maxScore = redis.call('ZRANGE', connectionsKey, -1, -1, 'WITHSCORES')
if maxScore[2] then
  redis.call('ZADD', usersKey, maxScore[2], userId)
end
-- 发布前已连接的账号在第一次有效心跳时补入。之后的续期不改变顺序。
if not redis.call('ZSCORE', KEYS[5], userId) then
  redis.call('ZADD', KEYS[5], redis.call('INCR', KEYS[6]), userId)
end
-- 本机路由可能漏掉进房广播。顺带检查确认标记，未进房时省去一次房间脚本调用。
-- HEXISTS 只看 joined 字段是否存在，真正续房时会再次核对登录和房间状态。
return 'OK|' .. nstr(expireAt) .. '|' .. redis.call('HEXISTS', KEYS[7], 'joined')
