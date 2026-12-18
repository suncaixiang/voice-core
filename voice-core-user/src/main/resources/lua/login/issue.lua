-- App 登录成功后，原子地替换同一账号的旧登录，建立新会话和凭证索引。
-- KEYS[1] 保存该账号当前的登录编号。ARGV[1] 是键前缀，[2] 是当前时间戳（毫秒）。
-- ARGV[3..4] 分别是会话和访问令牌的有效期（毫秒），[5..6] 是新登录编号、用户号。
-- ARGV[7..8] 是访问令牌和刷新令牌的哈希，[9..12] 是设备号、应用版本、平台和语言。
-- 返回 OK|访问令牌到期时间|会话到期时间|被替换的登录编号。首次登录时最后一段为空。

-- @include shared/time.lua
local accountKey = KEYS[1]
local prefix = ARGV[1]
local now = tonumber(ARGV[2])
local sessionTtl = math.floor(tonumber(ARGV[3]))
local accessTtl = math.floor(tonumber(ARGV[4]))
local sessionId = ARGV[5]
local userId = ARGV[6]
local accessHash = ARGV[7]
local refreshHash = ARGV[8]

-- 先记下本次实际替换的登录编号，供 Java 通知旧设备下线。事后重查可能读到另一次登录。
local old = redis.call('GET', accountKey)
if old and old ~= '' then
  local oldSessionKey = prefix .. 'session:' .. old
  -- 上次刷新后可能有两枚访问令牌同时有效。按字段顺序取出当前、宽限期内的访问令牌和刷新令牌的哈希。
  local oldTokens = redis.call('HMGET', oldSessionKey, 'currentAccessTokenHash',
      'previousAccessTokenHash', 'currentRefreshTokenHash')
  local oldAccess, oldPrev, oldRefresh = unpack(oldTokens)
  -- 新登录只删除这次覆盖的旧会话及其凭证，不影响其他登录。
  local obsolete = {oldSessionKey}
  if oldAccess and oldAccess ~= '' then obsolete[#obsolete+1] = prefix .. 'access:' .. oldAccess end
  if oldPrev and oldPrev ~= '' then obsolete[#obsolete+1] = prefix .. 'access:' .. oldPrev end
  if oldRefresh and oldRefresh ~= '' then obsolete[#obsolete+1] = prefix .. 'refresh:' .. oldRefresh end
  -- unpack 把待删键列表展开成 DEL 的多个参数，一次清掉旧登录的全部入口。
  redis.call('DEL', unpack(obsolete))
end

-- 绝对截止时间写入会话用于鉴权，Redis 键再按相对有效期自动回收。
local sessionKey = prefix .. 'session:' .. sessionId
local sessionExp = now + sessionTtl
local accessExp = now + accessTtl
-- 新会话还没有上一枚访问令牌。最近续期时间从登录时开始计算，避免首次请求立即重复续期。
redis.call('HSET', sessionKey,
  'sessionId', sessionId,
  'userId', userId,
  'deviceId', ARGV[9],
  'appVersion', ARGV[10],
  'platform', ARGV[11],
  'language', ARGV[12],
  'currentAccessTokenHash', accessHash,
  'previousAccessTokenHash', '',
  'currentRefreshTokenHash', refreshHash,
  'accessExpiresAt', nstr(accessExp),
  'previousAccessExpiresAt', '0',
  'sessionExpiresAt', nstr(sessionExp),
  'loginTime', nstr(now),
  'lastActiveTime', nstr(now),
  'lastRefreshTime', '0',
  'lastRenewalTime', nstr(now))
-- 按令牌哈希可反查登录编号。访问令牌独立过期，刷新令牌和账号索引与会话同寿命。
redis.call('PEXPIRE', sessionKey, px(sessionTtl))
redis.call('SET', prefix .. 'access:' .. accessHash, sessionId, 'PX', px(accessTtl))
redis.call('SET', prefix .. 'refresh:' .. refreshHash, sessionId, 'PX', px(sessionTtl))
redis.call('SET', accountKey, sessionId, 'PX', px(sessionTtl))
return 'OK|' .. nstr(accessExp) .. '|' .. nstr(sessionExp) .. '|' .. (old or '')
