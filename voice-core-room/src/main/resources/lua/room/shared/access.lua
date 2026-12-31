-- 申请和确认进房共用的准入检查。入口提供 room、uid、login 和初始 role，键名函数来自 context。
-- 校验失败返回拒绝码，踢出冷却附带剩余秒数。通过后入口可读取会话快照并调用 view() 生成结果。

local key = index(uid)
local p = prefix(room)
-- 进房和确认在写入前读取同一份用户和准入快照。
local state = call('HMGET',key,'room','login','sid','joined','passwordVerified')
-- joined 表示已经确认，verified 表示本次申请已通过验密。缺失字段由 Redis 返回 false。
local old, oldLogin, oldSid, joined, verified = unpack(state)
-- 同一账号可能已换设备。只有房间和登录都一致时，才有资格继续核对是否能复用会话。
local same = old==room and oldLogin==login
-- 房间解散标记优先于缓存完整性检查。
local owner, access, closed = unpack(call('MGET',p..'owner',p..'access',p..'closed'))
if closed then return 'closed' end
-- 拉黑和解除期间旧标记先失效。未回填时拒绝放行，密码错误次数也不会被改变。
local blacklist = p..'blacklist'
if call('SISMEMBER',blacklist,'ready')==0 then return 'busy' end
if call('SISMEMBER',blacklist,uid)==1 then return 'blacklisted' end
-- 只检查房主主动拉黑的方向，不向成员暴露个人拉黑原因。
if call('SISMEMBER',blacklist,'owner:'..uid)==1 then return 'denied' end
-- 在申请复用、密码计错和退出原房前拦截，确认时也禁止恢复被踢的会话。
local cooldown = call('PTTL',p..'kick:'..uid..':lock')
if cooldown>=0 then return 'kicked:'..math.max(1,math.ceil(cooldown/1000)) end
-- 管理员集合即使无人也应有 ready 标记。缺少标记表示缓存还未准备好，不能按普通成员放行。
if not owner or not access or call('SISMEMBER',p..'admins','ready')==0 then return 'busy' end
-- 只识别公开房和密码房，未知准入方式拒绝进入。
if access~='OPEN' and access~='PASSWORD' then return 'denied' end
local protected = access=='PASSWORD'
-- 先判房主，再判管理员。其余用户沿用入口传入的普通成员或游客身份。
if owner==uid then role='OWNER'
elseif call('SISMEMBER',p..'admins',uid)==1 then role='ADMIN' end

-- 进房和确认共用实时身份与返回结构。
local function view()
    -- 重试可能复用原申请，重新读取实际保存的会话和声网编号，避免返回本次请求临时生成的值。
    local current = call('HMGET',key,'sid','rtc','joined')
    -- joined 字段存在才算已确认。人数按已确认名单统计，房间还没有事件时版本从 0 开始。
    return cjson.encode({roomNo=room,sessionId=current[1],
        rtcUid=tonumber(current[2]),roomRole=role,confirmed=current[3]~=false,
        onlineCount=call('HLEN',p..'members'),version=tonumber(call('GET',p..'version') or '0')})
end
