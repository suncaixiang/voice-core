-- 申请进入房间或重试原申请。先检查权限和密码，再决定复用会话还是切换房间。
-- KEYS[1] 是房间键前缀。ARGV[1..5] 依次是广播频道、房间号、用户号、登录编号、新房间会话编号。
-- ARGV[6..9] 是初始角色、声网编号、请求编号和带版本的密码校验结果。后两项可以为空串。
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
-- 在切房前原子核对锁定与版本。不同登录设备共享同一房间、账号的滚动窗口。
local function checkPassword(version)
    -- 按房间、密码版本和用户号隔离失败记录。修改密码后使用新版本，旧密码的失败次数不会带过来。
    local scope = p..'password:'..version..':'..uid
    local lock = scope..':lock'
    local failures = scope..':fail'
    -- 先查锁再检查本次结果。PTTL 返回剩余毫秒数，向上取整后告知客户端还需等待多少秒。
    local ttl = call('PTTL',lock)
    if ttl>=0 then return 'locked:'..math.max(1,math.ceil(ttl/1000)) end
    -- Java 只传 pass 或 fail 和校验时的密码版本。结果缺失或版本过旧时要求重输，不计一次错误。
    if proof~='pass:'..version and proof~='fail:'..version then return 'password-required' end
    -- 有序集合的分数是每次失败的毫秒时间。移除一小时前及更早的记录，只统计最近一小时。
    call('ZREMRANGEBYSCORE',failures,'-inf',now-3600000)
    -- 相同失败请求只计一次，复用编号也不能换密码反复猜测。
    local attempt = requestId~='' and 'request:'..requestId or 'sid:'..sid
    -- 先识别已失败的请求，再处理成功结果，避免更换密码输入却复用同一个请求编号。
    if call('ZSCORE',failures,attempt) then return 'incorrect:'..(3-call('ZCARD',failures)) end
    if proof=='pass:'..version then
        -- 本次校验通过，清空该用户在本房间当前密码版本下的失败记录。返回 nil 表示可以继续进房。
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
-- 已确认用户及其原请求重试不受改密影响。待确认凭证只能用于原准入版本。
local needsPassword = protected and role~='OWNER' and role~='ADMIN'
local pending = same and not joined
-- 待确认期间若房主改密，旧授权不能继续用。房主和管理员始终免密。
if needsPassword and pending and oldVersion~=info[3] then same=false end
if not same and needsPassword then
    local failure = checkPassword(info[3])
    if failure then return failure end
end
if not same then
    -- 新申请已经通过校验才退出仍有效的原房间，密码错误不会导致用户丢失原会话。
    if old then leave(uid) end
    call('HSET',key,'room',room,'sid',sid,'login',login,'rtc',rtc)
    -- 仅需密码的申请保存校验过的版本，确认进房时还会再比对一次。
    if needsPassword then call('HSET',key,'passwordVersion',info[3]) end
    -- 先写待确认截止时间，暂不加入成员名单。确认成功后再改成正式的成员心跳截止时间。
    call('ZADD',beats,now+tonumber(confirmTtl),uid)
    -- 保存请求编号到房间会话编号的映射，网络重试时返回同一会话。
    if retryKey then call('SET',retryKey,sid,'EX',tonumber(requestTtl)) end
end
-- 返回实际保存在 Redis 中的会话。复用时声网编号也必须沿用原值。
return view()
