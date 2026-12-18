-- 退出登录和刷新令牌重放共用的撤销函数。依赖入口提供的 prefix、markTtl 和 px。
-- sessionId 指定要撤销的登录。主动退出传入已校验的 accountKey，重放时省略该参数。
-- 函数仅更新 Redis，具体返回状态由调用它的入口决定。

local function dropSession(sessionId, accountKey)
  if not sessionId or sessionId == '' then
    return
  end
  local sessionKey = prefix .. 'session:' .. sessionId
  -- 一次取出账号和三种凭证哈希，避免只删除会话后留下仍能定位到它的索引。
  local fields = redis.call('HMGET', sessionKey, 'userId', 'currentAccessTokenHash',
      'previousAccessTokenHash', 'currentRefreshTokenHash')
  local userId, curA, prevA, curR = fields[1], fields[2] or '', fields[3] or '', fields[4] or ''
  -- 先收集要删除的键。撤销标记单独设置过期时间，让后续请求能区分注销和过期。
  local obsolete = {sessionKey}
  if curA ~= '' then
    obsolete[#obsolete+1] = prefix .. 'access:' .. curA
    redis.call('SET', prefix .. 'revoked:' .. curA, '1', 'PX', px(markTtl))
  end
  -- 宽限期内的旧访问令牌也要立即失效，否则退出后仍可能收到旧请求。
  if prevA ~= '' then
    obsolete[#obsolete+1] = prefix .. 'access:' .. prevA
    redis.call('SET', prefix .. 'revoked:' .. prevA, '1', 'PX', px(markTtl))
  end
  -- 撤销刷新令牌，防止客户端使用它换回新凭证。
  if curR ~= '' then
    obsolete[#obsolete+1] = prefix .. 'refresh:' .. curR
    redis.call('SET', prefix .. 'revoked-refresh:' .. curR, '1', 'PX', px(markTtl))
  end
  -- 主动退出已按账号读取当前会话。重放检测从旧标记进入，必须另行比对以保留新登录。
  if accountKey then
    obsolete[#obsolete+1] = accountKey
  elseif userId and userId ~= '' then
    local userKey = prefix .. 'user:' .. userId
    if redis.call('GET', userKey) == sessionId then obsolete[#obsolete+1] = userKey end
  end
  -- unpack 将已核对的键逐个传给 DEL，保留刚写入的撤销标记。
  redis.call('DEL', unpack(obsolete))
end
