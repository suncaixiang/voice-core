-- App 业务请求用访问令牌鉴权。达到续期间隔时，同时延长会话、刷新令牌和账号索引。
-- KEYS[1] 是访问令牌到登录编号的映射，KEYS[2] 是该令牌的撤销标记。
-- ARGV[1..3] 是键前缀、当前毫秒时间戳、访问令牌哈希，[4..5] 是续期间隔和会话有效期（毫秒）。
-- 通过时返回 OK|登录编号|用户号，已撤销返回 REVOKED，其余无效或过期凭证返回 INVALID。

-- @include shared/time.lua
local accessKey = KEYS[1]
local revokedKey = KEYS[2]
local prefix = ARGV[1]
local now = tonumber(ARGV[2])
local hash = ARGV[3]

-- 访问令牌映射不存在时，再查撤销标记，区分主动退出和自然过期。
local sessionId = redis.call('GET', accessKey)
if not sessionId or sessionId == '' then
  local mark = redis.call('GET', revokedKey)
  if mark and mark ~= '' then
    return 'REVOKED'
  end
  return 'INVALID'
end

local sessionKey = prefix .. 'session:' .. sessionId
-- 一次读取校验及续期字段。登录被替换或撤销时不创建新会话。
local state = redis.call('HMGET', sessionKey, 'userId', 'currentAccessTokenHash',
    'previousAccessTokenHash', 'accessExpiresAt', 'previousAccessExpiresAt',
    'sessionExpiresAt', 'lastRenewalTime', 'currentRefreshTokenHash')
local userId = state[1]
if not userId or userId == '' then return 'REVOKED' end
-- state 的位置与上方 HMGET 字段一一对应。当前令牌用自身截止时间，上一枚只能用宽限期截止时间。
local accessExp
if hash == state[2] then
  accessExp = state[4]
elseif hash == state[3] then
  accessExp = state[5]
else
  return 'INVALID'
end
-- 会话和令牌必须都在有效期内。缺失截止时间按 0 处理，防止错误续期。
if now >= tonumber(state[6] or '0') or now >= tonumber(accessExp or '0') then
  return 'INVALID'
end

-- 间隔内只认证，不写活跃时间。短会话的续期间隔不能超过自身有效期的一半。
local sessionTtl = math.floor(tonumber(ARGV[5]))
local interval = math.min(tonumber(ARGV[4]), math.floor(sessionTtl / 2))
-- 按上次实际续期时间计算间隔。配置为 0 时每次有效请求都会进入此分支。
if now - tonumber(state[7] or '0') >= interval then
  redis.call('HSET', sessionKey, 'lastActiveTime', nstr(now),
      'sessionExpiresAt', nstr(now + sessionTtl), 'lastRenewalTime', nstr(now))
  -- 即使用上一枚令牌通过了校验，也只延长会话及当前刷新令牌，访问令牌始终按原期限到期。
  redis.call('PEXPIRE', sessionKey, px(sessionTtl))
  -- PEXPIRE 对已删除的键返回 0，不会重新创建已失效的刷新凭证。
  if state[8] and state[8] ~= '' then
    redis.call('PEXPIRE', prefix .. 'refresh:' .. state[8], px(sessionTtl))
  end
  -- 账号索引还用于 WebSocket 识别当前登录，必须与会话同时过期。
  redis.call('PEXPIRE', prefix .. 'user:' .. userId, px(sessionTtl))
end
return 'OK|' .. sessionId .. '|' .. userId
