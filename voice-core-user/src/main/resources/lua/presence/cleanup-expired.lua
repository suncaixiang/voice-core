-- 定时清理全站在线索引中已超时的用户。Java 查询候选之后可能有新心跳，需要再次核对。
-- KEYS[1] 按用户记录最晚连接截止时间，KEYS[2] 按上线序号排列用户。
-- ARGV[1] 是在线状态键前缀，ARGV[2] 起是本批候选用户号。
-- 无需记录下线时返回 OK，否则返回 OFFLINE|用户号列表，用户号以逗号分隔，交给 Java 批量写下线时间。

-- @include shared/clock.lua
local usersKey = KEYS[1]
local prefix = ARGV[1]
local nowMs = now_ms()
local offline = {}
-- Java 端限制每批最多 1000 人，避免展开无界参数。重新上线或被其他实例清理的账号直接跳过。
if #ARGV < 2 then return 'OK' end
-- unpack 从第 2 个参数开始展开用户号。ZMSCORE 按传入顺序一次返回所有分数。
local deadlines = redis.call('ZMSCORE', usersKey, unpack(ARGV, 2))
for i = 2, #ARGV do
  -- 第一位参数是前缀，所以第 i 个参数的分数位于 i-1。不存在的成员返回 false。
  local deadline = deadlines[i - 1]
  if deadline and tonumber(deadline) < nowMs then
    local userId = ARGV[i]
    local connections = prefix .. 'user:' .. userId .. ':connections'
    -- 从连接集合末尾取出最晚过期的一条。WITHSCORES 的第 2 项是截止毫秒，空集合则取不到。
    local latest = redis.call('ZRANGE', connections, -1, -1, 'WITHSCORES')[2]
    if latest and tonumber(latest) >= nowMs then
      -- 仍有活跃连接时只修正索引，截止时间相等也属于在线。
      redis.call('ZREMRANGEBYSCORE', connections, '-inf', '(' .. nstr(nowMs))
      redis.call('ZADD', usersKey, latest, userId)
    else
      -- 最晚一条都已过期时，集合内已没有有效连接，可以删除这个用户的整个连接集合。
      if latest then redis.call('DEL', connections) end
      offline[#offline + 1] = userId
    end
  end
end
-- 两份全站索引必须同步清理。空列表提前返回，避免调用没有成员参数的 ZREM。
if #offline == 0 then return 'OK' end
redis.call('ZREM', usersKey, unpack(offline))
redis.call('ZREM', KEYS[2], unpack(offline))
return 'OFFLINE|' .. table.concat(offline, ',')
