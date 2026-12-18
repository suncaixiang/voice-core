-- 退出或顶号后，清理旧登录的 WebSocket 连接，按登录编号通知各实例关闭对应连接。
-- KEYS[1..4] 是全站用户截止时间索引、该用户的连接集合、账号当前登录索引、上线排序集合。
-- ARGV[1..2] 是用户号和连接详情键前缀，[3] 是应保留的新登录编号，退出时为空串。
-- ARGV[4..5] 是踢人频道和原因（LOGOUT 或 REPLACED）。
-- 原本在线且清理后已无有效连接时返回 BECAME_OFFLINE，其余情况返回 OK。

local current = redis.call('GET', KEYS[3])
-- 退出时若已有新登录，或顶号时当前登录又发生了变化，说明这次通知已经过时。
if (ARGV[3]=='' and current) or (ARGV[3]~='' and current~=ARGV[3]) then return 'OK' end
-- 先按 Redis 时间记录清理前是否在线，避免给本来已经离线的账号重复写下线时间。
local t = redis.call('TIME')
local now = t[1]*1000 + math.floor(t[2]/1000)
local score = tonumber(redis.call('ZSCORE',KEYS[1],ARGV[1]) or '0')
local removed = {}
-- 一次只保留一小页连接编号。删除失效成员后，仅跳过本页仍保留的连接。
local offset, size = 0, 128
while true do
  -- 每次最多取 128 条，限制临时列表大小。所有页面在同一次脚本内处理。
  local ids = redis.call('ZRANGE', KEYS[2], offset, offset + size - 1)
  local stale = {}
  for _,id in ipairs(ids) do
    local key = ARGV[2] .. id
    local sid = redis.call('HGET', key, 'sessionId')
    -- 连接详情已经过期，或连接属于旧登录时，将它从本页移除。新登录的连接保持不变。
    if not sid or sid ~= current then
      redis.call('DEL', key)
      stale[#stale + 1] = id
      -- 同一旧登录可能有多条连接，用登录编号作为表的键，确保只发一次踢人消息。
      if sid then removed[sid] = true end
    end
  end
  if #stale > 0 then redis.call('ZREM', KEYS[2], unpack(stale)) end
  if #ids < size then break end
  -- 删除后后面的成员会向前移动。例如读到 128 条、删掉 100 条，下一页只能跳过保留的 28 条。
  offset = offset + #ids - #stale
end
-- TARGET_ 要求订阅端只关闭消息中指定的旧登录，避免把同账号刚连上的新设备一起踢掉。
for sid in pairs(removed) do
  redis.call('PUBLISH',ARGV[4],ARGV[1]..'|'..sid..'|TARGET_'..ARGV[5])
end
-- 按分数从高到低取第一条。若新登录已有活跃连接，修正账号截止时间并保留原上线位置。
local last = redis.call('ZREVRANGE',KEYS[2],0,0,'WITHSCORES')
if last[2] and tonumber(last[2])>=now then
  redis.call('ZADD',KEYS[1],last[2],ARGV[1])
  return 'OK'
end
-- 没有有效连接时同时移除两份全站索引。只有清理前在线才报告状态变化。
redis.call('ZREM',KEYS[1],ARGV[1])
redis.call('ZREM',KEYS[4],ARGV[1])
if score>=now then return 'BECAME_OFFLINE' end
return 'OK'
