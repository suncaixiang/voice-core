-- 关闭一条 WebSocket 连接。仅在最后一条有效连接消失时将账号标为离线。
-- KEYS[1..4] 是全站用户截止时间索引、该用户的连接集合、连接详情和最近上线排序集合。
-- ARGV[1] 是用户号，ARGV[2] 是本次关闭的连接编号。
-- 首次检测到下线返回 OK|BECAME_OFFLINE，重复关闭或仍有其他连接返回 OK|0。

-- @include shared/clock.lua
local usersKey = KEYS[1]
local connectionsKey = KEYS[2]
local connKey = KEYS[3]
local userId = ARGV[1]
local connectionId = ARGV[2]

-- 按连接编号移除本条记录，避免旧连接的关闭回调误删刚建立的新连接。
local removed = redis.call('ZREM', connectionsKey, connectionId)
redis.call('DEL', connKey)
-- ZREM 返回 0 说明这条连接已不存在，重复回调不能再次触发下线。
if removed == 0 then
  return 'OK|0'
end

local nowMs = now_ms()
-- 剔除已超时但尚未收到关闭回调的连接，截止时间等于当前毫秒的连接仍保留。
redis.call('ZREMRANGEBYSCORE', connectionsKey, '-inf', '(' .. nstr(nowMs))
-- 集合删除最后一条连接时自动消失，直接取最大分数同时判断是否为空。
local maxScore = redis.call('ZRANGE', connectionsKey, -1, -1, 'WITHSCORES')
if not maxScore[2] then
  -- 没有剩余连接时，账号必须同时从在线人数统计和最近上线列表中消失。
  redis.call('ZREM', usersKey, userId)
  redis.call('ZREM', KEYS[4], userId)
  return 'OK|BECAME_OFFLINE'
end
-- 账号仍在线。用剩余连接中最晚的截止时间修正全站索引，不改变上线顺序。
redis.call('ZADD', usersKey, maxScore[2], userId)
return 'OK|0'
