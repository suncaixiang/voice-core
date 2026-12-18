-- App 退出或强制下线时撤销登录。读取和比对登录编号必须与删除会话在同一次脚本内完成。
-- KEYS[1] 是账号当前登录的索引。ARGV[1] 是键前缀，[2] 是撤销标记保留毫秒数。
-- ARGV[3] 是预期登录编号，空串表示直接撤销该账号当前的登录。
-- 编号不符返回 STALE，否则返回 OK|撤销的登录编号。已无会话时编号为空。

-- @include shared/time.lua
local accountKey = KEYS[1]
local prefix = ARGV[1]
local markTtl = math.floor(tonumber(ARGV[2]))
-- @include shared/drop-session.lua

-- 设备退出只针对发起请求时的登录。若账号已经重新登录，迟到的退出请求不能踢掉新设备。
local sessionId = redis.call('GET', accountKey)
if ARGV[3] and ARGV[3] ~= '' and sessionId ~= ARGV[3] then return 'STALE' end
if sessionId and sessionId ~= '' then
  -- 传入已核对的账号索引，连同会话、当前及宽限期内的凭证一起清理。
  dropSession(sessionId, accountKey)
end
-- Java 按这里返回的登录编号清理房间和在线连接，无需再查已经变化的账号索引。
return 'OK|' .. (sessionId or '')
