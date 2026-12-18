-- 客户端完成进房后确认申请，把待确认会话加入正式成员名单。重复确认不能重复计数或广播。
-- KEYS[1] 是房间键前缀。ARGV[1..5] 是广播频道、房间号、用户号、登录编号、房间会话编号。
-- ARGV[6] 是初始角色，[7] 是正式成员心跳有效期（毫秒）。
-- 成功返回会话 JSON。会话不符返回 invalid，密码版本过期返回 password-required，
-- 房间关闭、缓存未就绪或准入方式异常分别返回 closed、busy、denied。

-- @include shared/context.lua
local room, uid, login, sid, role, memberTtl = unpack(ARGV, 2)
-- @include shared/emit.lua
-- @include shared/remove-member.lua
-- @include shared/access.lua
-- 先清理超时申请。即使定时回收还未执行，超过确认时限的申请也不能变成正式成员。
if old and tonumber(call('ZSCORE',beats,uid) or '0')<=now then leave(uid) same=false end
-- same 已核对房间和登录编号。还要核对本次申请的 sid，防止迟到的确认误用后一次申请。
if not same or oldSid~=sid then return 'invalid' end
-- 已确认用户及其原请求重试不受改密影响。待确认凭证只能用于原准入版本。
local needsPassword = protected and role~='OWNER' and role~='ADMIN'
if needsPassword and not joined and oldVersion~=info[3] then
    -- 确认前密码已变更，先释放旧申请和声网凭证，再要求用户按新密码申请。
    leave(uid)
    return 'password-required'
end
if not joined then
    -- 只有首次确认才写入加入时间。成员表用于查人数和会话，排序集合按加入时间排列。
    call('HSET',key,'joined',now)
    call('HSET',p..'members',uid,cjson.encode({sessionId=sid,joinTime=now}))
    call('ZADD',p..'order',now,uid)
    -- 只有确认在房的用户才进入在线房间索引，申请未确认不占人数。
    local deadline = now+tonumber(memberTtl)
    -- 全局心跳供过期清理，房内截止时间供在线人数统计。二者从确认这一刻起同步计时。
    call('ZADD',beats,deadline,uid)
    call('ZADD',p..'deadlines',deadline,uid)
    -- NX 仅在房间尚未上榜时加入，后续成员进房不会重复创建房间条目。
    call('ZADD',onlineRooms,'NX',0,room)
    -- 先更新所有索引再广播，这样事件里的成员数已经包含本次加入的用户。
    emit(room,uid,'ROOM_MEMBER_JOINED',role)
end
-- 已确认的重复请求也返回最新会话快照，保留原加入时间和事件版本。
return view()
