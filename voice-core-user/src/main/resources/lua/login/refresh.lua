-- App 刷新凭证。一次请求只允许轮换一次，重复请求按重试窗口和重放策略处理。
-- KEYS[1..3] 依次是旧刷新令牌的登录映射、已使用记录和撤销标记。
-- ARGV[1..3] 是键前缀、当前毫秒时间戳、旧刷新令牌哈希。
-- ARGV[4..6] 是新访问令牌哈希、新刷新令牌哈希和 Java 加密后的新凭证对。
-- ARGV[7..10] 分别是访问令牌有效期、旧访问令牌宽限期、已使用记录保留期、重试窗口（毫秒）。
-- ARGV[11] 为 1 时检测重放，[12] 是窗口内次数上限，[13..14] 是限流窗口和撤销标记有效期（毫秒）。
-- 首次成功返回 OK|访问令牌到期时间|会话到期时间|用户号|登录编号。
-- 可重试时返回 IDEMPOTENT 和校验所需的数据。其余状态为 REVOKED、INVALID、REUSED 或 RATE。

-- @include shared/time.lua
local refreshKey = KEYS[1]
local usedKey = KEYS[2]
local revokedRefreshKey = KEYS[3]
local prefix = ARGV[1]
local now = tonumber(ARGV[2])
local oldHash = ARGV[3]
local newAccessHash = ARGV[4]
local newRefreshHash = ARGV[5]
local cipher = ARGV[6]
local accessTtlCfg = math.floor(tonumber(ARGV[7]))
local grace = math.floor(tonumber(ARGV[8]))
local usedTtl = math.floor(tonumber(ARGV[9]))
local idempotency = math.floor(tonumber(ARGV[10]))
local replay = ARGV[11]
local rateLimit = math.floor(tonumber(ARGV[12]))
local rateWindow = math.floor(tonumber(ARGV[13]))
local markTtl = math.floor(tonumber(ARGV[14]))
-- @include shared/drop-session.lua

-- 已使用记录按换行分隔使用时间、登录编号和密文。只找前两个分隔符，缺失时不能复用结果。
local function readUsed(used)
  local nl = string.char(10)
  local first = string.find(used, nl, 1, true)
  if not first then
    return nil, nil, nil
  end
  local created = tonumber(string.sub(used, 1, first - 1))
  local rest = string.sub(used, first + 1)
  local second = string.find(rest, nl, 1, true)
  if not second then
    return nil, nil, nil
  end
  return created, string.sub(rest, 1, second - 1), string.sub(rest, second + 1)
end

-- 按登录编号限流，轮换令牌也沿用同一计数。仅第一次设置过期时间，避免请求不断推迟窗口结束。
local function limited(id)
  local rateKey = prefix .. 'refresh-rate:' .. id
  local n = redis.call('INCR', rateKey)
  if n == 1 then
    redis.call('PEXPIRE', rateKey, px(rateWindow))
  end
  return n > rateLimit
end

-- 先查旧令牌是否仍可使用。并发刷新中只有第一个请求能读到映射，后到的请求转查使用记录。
local sessionId = redis.call('GET', refreshKey)
if not sessionId or sessionId == '' then
  local used = redis.call('GET', usedKey)
  if used and used ~= '' then
    local created, storedSession, body = readUsed(used)
    if created and body and body ~= '' then
      -- 仍在重试窗口内，尝试取回上次结果，避免再签发一对凭证或重复计入限流。
      if now - created <= idempotency then
        -- 同一快照返回当前轮换的哈希及期限，Java 解密后核对，兼容旧的幂等缓存格式。
        if storedSession then
          local active = redis.call('HMGET', prefix .. 'session:' .. storedSession,
              'accessExpiresAt', 'sessionExpiresAt', 'currentRefreshTokenHash')
          -- 原登录必须仍有效。若 R1 换到 R2 后又换到 R3，R1 对应的密文里仍是 R2。
          -- Java 会比对密文中的刷新令牌与此处返回的当前哈希，发现已轮换时拒绝交付旧结果。
          if active[3] and active[3] ~= '' and tonumber(active[2] or '0') > now then
            return 'IDEMPOTENT|' .. (active[1] or '0') .. '|' .. active[2] .. '|' .. active[3] .. '|' .. body
          end
        end
        -- 登录已失效时不能仅凭缓存恢复它。有撤销标记就明确告知客户端，否则按无效凭证处理。
        if redis.call('GET', revokedRefreshKey) then
          return 'REVOKED'
        end
        return 'INVALID'
      end
      -- 超过重试窗口仍提交已用令牌时，按配置撤销原登录。另一次新登录不受影响。
      if replay == '1' then
        dropSession(storedSession)
        return 'REUSED'
      end
    end
  end
  -- 无可复用结果时，区分主动撤销与凭证无效或过期。
  if redis.call('GET', revokedRefreshKey) then
    return 'REVOKED'
  end
  return 'INVALID'
end

-- 只有仍能定位到登录的刷新请求才计数。超限直接返回，原凭证依旧有效。
if limited(sessionId) then
  return 'RATE'
end

-- 反查到登录编号后，再核对会话中的当前刷新令牌哈希，拒绝已被替换的旧映射。
local sessionKey = prefix .. 'session:' .. sessionId
local state = redis.call('HMGET', sessionKey, 'currentRefreshTokenHash', 'sessionExpiresAt',
    'currentAccessTokenHash', 'accessExpiresAt', 'previousAccessTokenHash', 'userId')
if not state[1] or not state[6] then return 'REVOKED' end
if state[1] ~= oldHash then return 'INVALID' end
local sessExp = tonumber(state[2] or '0')
if now >= sessExp then
  return 'INVALID'
end

-- 刷新只换凭证，不延长登录。即使配置的访问令牌有效期更长，也不能晚于会话截止时间。
local remain = sessExp - now
local accessTtl = accessTtlCfg
if accessTtl > remain then
  accessTtl = remain
end
if accessTtl < 1 then
  return 'INVALID'
end

-- 只保留最近一枚旧访问令牌作为过渡。再次轮换时移除更早一枚，即使它的宽限期还没结束。
local oldAccess = state[3] or ''
local oldAccessExp = tonumber(state[4] or '0')
local older = state[5] or ''
if older ~= '' then
  redis.call('DEL', prefix .. 'access:' .. older)
end

local previous = ''
local previousExp = 0
-- 为刷新前已发出的请求保留短暂宽限期，取原剩余时间和配置宽限期的较小值。
if oldAccess ~= '' and oldAccessExp > now then
  local left = oldAccessExp - now
  if left > grace then
    left = grace
  end
  previous = oldAccess
  previousExp = now + left
  redis.call('SET', prefix .. 'access:' .. oldAccess, sessionId, 'PX', px(left))
elseif oldAccess ~= '' then
  -- 已经到期的访问令牌不能因为刷新又被激活。
  redis.call('DEL', prefix .. 'access:' .. oldAccess)
end

-- 新凭证仍指向同一登录。删除旧刷新映射后，旧令牌只能进入前面的重试或重放分支。
local accessExp = now + accessTtl
redis.call('SET', prefix .. 'access:' .. newAccessHash, sessionId, 'PX', px(accessTtl))
redis.call('SET', prefix .. 'refresh:' .. newRefreshHash, sessionId, 'PX', px(remain))
redis.call('DEL', refreshKey)
-- 使用记录的保留期与重试窗口分开。窗口结束后仍需靠这条记录识别重放。
local nl = string.char(10)
redis.call('SET', usedKey, nstr(now) .. nl .. sessionId .. nl .. cipher, 'PX', px(usedTtl))
-- 把会话内的哈希和截止时间一起切换到本次轮换的结果，供下一次鉴权核对。
redis.call('HSET', sessionKey,
  'currentAccessTokenHash', newAccessHash,
  'previousAccessTokenHash', previous,
  'currentRefreshTokenHash', newRefreshHash,
  'accessExpiresAt', nstr(accessExp),
  'previousAccessExpiresAt', nstr(previousExp),
  'lastRefreshTime', nstr(now))
-- 按原会话剩余时间同步账号索引和会话的过期时间，避免单靠刷新一直保持登录。
redis.call('PEXPIRE', sessionKey, px(remain))
local userId = state[6]
if userId and userId ~= '' then
  redis.call('PEXPIRE', prefix .. 'user:' .. userId, px(remain))
end
return 'OK|' .. nstr(accessExp) .. '|' .. nstr(sessExp) .. '|' .. userId .. '|' .. sessionId
