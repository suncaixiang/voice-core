-- 解散房间时立即停止准入并广播，再分批清理用户会话，避免一次处理大房间的所有成员。
-- KEYS[1] 是房间键前缀。ARGV[1..3] 是广播频道、房间号、单批最多处理的成员数。
-- 返回 more 时 Java 继续领取下一批，返回 ok 表示该房间已没有待清理的成员。

-- @include shared/context.lua
local room, limit = unpack(ARGV, 2)
-- @include shared/emit.lua
-- @include shared/remove-member.lua
local p = prefix(room)
-- 原子关闭并移走名单，重试只继续回收，不能重复广播。
local pending = p..'closing'
-- SETNX 只在首次写入 closed 时返回 1。后续调用直接处理上次留下的待清名单。
if call('SETNX',p..'closed','1')==1 then
    if call('EXISTS',p..'members')==1 then
        -- 将正式名单原子改名为 closing，正常查询立即看不到成员，后续仍能找到待清理的用户。
        call('RENAME',p..'members',pending)
        -- 进程中断时心跳任务仍负责回收用户索引，临时名单不能永久残留。
        call('EXPIRE',pending,86400)
    end
    -- UNLINK 先移除排序、截止时间、管理员、房主、准入方式和黑名单的键，大集合的内存可异步释放。
    call('UNLINK',p..'order',p..'deadlines',p..'admins',p..'owner',p..'access',p..'blacklist')
    call('ZREM',onlineRooms,room)
    -- 只发送一次整房解散事件，清理每个成员时不再发送单独的退出事件。
    emit(room,'','ROOM_DISSOLVED')
end
-- 提交线程只关闭准入并广播，后续领取任务的工作线程再回收成员。
if tonumber(limit)==0 then return 'more' end
-- 每批只处理有限个用户，已经切房的用户保留新会话。
-- 空房和重复关闭时没有待处理名单，Redis 6.2 可能返回空值。
-- HRANDFIELD 用正数指定数量，随机取出至多 limit 个不重复的用户号，无需维护分页位置。
local users = call('HRANDFIELD',pending,tonumber(limit))
if not users or #users==0 then return 'ok' end
-- 把原房间号传给 leave，让它核对当前归属。两批之间已切房的用户保留新房间会话。
for _,u in ipairs(users) do leave(u,room) end
-- 已经切房的用户也应移出旧房的待清名单，单批上限 1000。
call('HDEL',pending,unpack(users))
-- 不足一批说明名单已取完。恰好满批时再检查剩余人数，避免多发一次空请求。
if #users==tonumber(limit) and call('HLEN',pending)>0 then return 'more' end
return 'ok'
