-- 申请进入房间或重试原申请。先检查权限和密码，再决定复用会话还是切换房间。
-- KEYS[1] 是房间键前缀。ARGV[1..5] 依次是广播频道、房间号、用户号、登录编号、新房间会话编号。
-- ARGV[6..9] 是初始角色、声网编号、请求编号和密码校验结果。后两项可以为空串。
-- ARGV[10] 是确认时限（毫秒），ARGV[11] 是请求去重记录的保留时间（秒）。
-- 成功返回房间会话 JSON。原申请失效返回 invalid，准入失败返回 closed、busy 或 denied。
-- 密码相关结果为 password-required、incorrect:剩余次数、locked:剩余秒数。

-- @include shared/context.lua
-- 公共片段已取走首个参数作为频道。unpack 从第 2 项开始，按顺序分配给下面的业务变量。
local room, uid, login, sid, role, rtc, requestId, proof, confirmTtl, requestTtl = unpack(ARGV, 2)
-- @include shared/emit.lua
-- @include shared/remove-member.lua
-- @include shared/access.lua
-- access 读出了原房间和登录。原会话到期或缺少心跳时先清理，同时取消复用资格，防止再次退房。
if old and tonumber(call('ZSCORE',beats,uid) or '0')<=now then leave(uid) old=false same=false end
-- 切房前原子检查锁定与验密结果，同账号跨设备共用错误次数。
local function checkPassword()
    -- 按房间和账号累计错误，改密不重置次数或锁定期限。
    local scope = p..'password:'..uid
    local lock = scope..':lock'
    local failures = scope..':fail'
    -- 先查锁再检查本次结果。PTTL 返回剩余毫秒数，向上取整后告知客户端还需等待多少秒。
    local ttl = call('PTTL',lock)
    if ttl>=0 then return 'locked:'..math.max(1,math.ceil(ttl/1000)) end
    -- Java 只传 pass 或 fail。缺少验密结果时要求输入密码，不计错。
    if proof~='pass' and proof~='fail' then return 'password-required' end
    -- 有序集合的分数是每次失败的毫秒时间。移除一小时前及更早的记录，只统计最近一小时。
    call('ZREMRANGEBYSCORE',failures,'-inf',now-3600000)
    -- 相同失败请求只计一次，复用编号也不能换密码反复猜测。
    local attempt = requestId~='' and 'request:'..requestId or 'sid:'..sid
    -- 先识别已失败的请求，再处理成功结果，避免更换密码输入却复用同一个请求编号。
    if call('ZSCORE',failures,attempt) then return 'incorrect:'..(3-call('ZCARD',failures)) end
    if proof=='pass' then
        -- 本次校验通过，清空该用户在本房间的失败记录。返回 nil 表示可以继续进房。
        call('DEL',failures)
        return nil
    end
    -- 请求编号缺失时使用会话编号区分尝试。EXPIRE 仅用于回收闲置记录，计数窗口由上面的时间筛选决定。
    call('ZADD',failures,now,attempt)
    call('EXPIRE',failures,3600)
    local count = call('ZCARD',failures)
    if count<3 then return 'incorrect:'..(3-count) end
    -- 第三次失败从当前时刻起锁定一小时。锁单独计时，最早一次失败过期也不会提前解锁。
    call('SET',lock,'1','EX',3600)
    call('DEL',failures)
    return 'locked:3600'
end

-- 同一次申请重试复用会话。已被替换或已离开的申请不能重新占用房间。
local retryKey
if requestId~='' then
    retryKey = base..'user:'..uid..':join:'..login..':'..requestId
    local previous = call('GET',retryKey)
    -- 请求编号对应的会话必须仍是当前会话，否则旧请求会把用户从已经切换的新房间拉回来。
    if previous and (not same or previous~=oldSid) then return 'invalid' end
    -- 有请求编号但没有匹配的去重记录，按一次新申请处理。
    same = previous and same
elseif same and joined then
    -- 未提供请求编号时，只能复用同一登录尚待确认的申请，已确认会话走新申请流程。
    same = false
end
-- 已通过验密的申请在确认期限内仍可复用，改密只影响新申请。
local needsPassword = protected and role~='OWNER' and role~='ADMIN'
local pending = same and not joined
-- 原先免密的申请若已失去免密资格，须先通过密码校验。
if needsPassword and pending and not verified then same=false end
if not same and needsPassword then
    local failure = checkPassword()
    if failure then return failure end
end
if not same then
    -- 新申请已经通过校验才退出仍有效的原房间，密码错误不会导致用户丢失原会话。
    if old then leave(uid) end
    call('HSET',key,'room',room,'sid',sid,'login',login,'rtc',rtc)
    -- 只记录本次会话已通过验密，改密后重试和确认仍然有效。
    if needsPassword then call('HSET',key,'passwordVerified','1') end
    -- 先写待确认截止时间，暂不加入成员名单。确认成功后再改成正式的成员心跳截止时间。
    call('ZADD',beats,now+tonumber(confirmTtl),uid)
    -- 保存请求编号到房间会话编号的映射，网络重试时返回同一会话。
    if retryKey then call('SET',retryKey,sid,'EX',tonumber(requestTtl)) end
end
-- 返回实际保存在 Redis 中的会话。复用时声网编号也必须沿用原值。
return view()
