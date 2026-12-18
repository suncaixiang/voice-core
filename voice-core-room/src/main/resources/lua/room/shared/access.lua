-- 申请和确认进房共用的准入检查。入口提供 room、uid、login 和初始 role，键名函数来自 context。
-- 校验失败直接结束入口并返回 closed、busy 或 denied。通过后入口可读取会话快照并调用 view() 生成结果。

local key = index(uid)
local p = prefix(room)
-- 进房和确认在写入前读取同一份用户和准入快照。
local state = call('HMGET',key,'room','login','sid','joined','passwordVersion')
-- HMGET 按给定顺序返回字段，缺失项为 false。joined 有值表示已经确认，oldVersion 是申请时的密码版本。
local old, oldLogin, oldSid, joined, oldVersion = unpack(state)
-- 同一账号可能已换设备。只有房间和登录都一致时，才有资格继续核对是否能复用会话。
local same = old==room and oldLogin==login
-- info 的四项依次对应房主、准入方式、当前密码版本和解散标记。解散标记优先于缓存完整性检查。
local info = call('HMGET',p..'info','owner','access','passwordVersion','closed')
if info[4] then return 'closed' end
-- 管理员集合即使无人也应有 ready 标记。缺少标记表示缓存还未准备好，不能按普通成员放行。
if not info[1] or not info[2] or call('SISMEMBER',p..'admins','ready')==0 then return 'busy' end
-- 只识别公开房和密码房。未知准入方式或密码房缺少版本时，无法安全判断权限。
if info[2]~='OPEN' and info[2]~='PASSWORD' then return 'denied' end
local protected = info[2]=='PASSWORD'
if protected and not info[3] then return 'denied' end
-- 先判房主，再判管理员。其余用户沿用入口传入的普通成员或游客身份。
if info[1]==uid then role='OWNER'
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
