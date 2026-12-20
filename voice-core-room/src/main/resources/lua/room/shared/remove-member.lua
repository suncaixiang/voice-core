-- 退房、切房、解散和超时清理共用的退出逻辑。依赖 context 的键名函数和 emit 的广播函数。
-- leave(u, closingRoom) 按用户号清理会话。仅解散时传入原房间号 closingRoom。
-- 已清理返回撤权任务键，拉黑时可优先处理。没有房间索引或用户已切离待解散房间时返回 false。

-- TIME 返回秒和微秒。整个入口共用一次换算后的毫秒时间，批量清理时所有成员采用相同的判定时刻。
local clock = call('TIME')
local now = clock[1]*1000 + math.floor(clock[2]/1000)
local function leave(u,closingRoom)
    local key = index(u)
    -- 按用户索引读取当前房间、确认时间和旧声网编号。尚未确认的申请也可能已经拿到声网凭证。
    local state = call('HMGET',key,'room','joined','rtc')
    local r, active, rtc = unpack(state)
    -- 解散分批进行，旧房间的回收任务不能让已切房的成员离开新房间。
    if not r or (closingRoom and closingRoom~=r) then return false end
    local p = prefix(r)
    -- 把旧声网编号加入撤权队列，分数为首次可领取时间。Java 异步处理，避免误撤新会话的凭证。
    local task = 'revoke:'..r..':'..rtc..':'..now
    call('ZADD',base..'heartbeat:revoke',now,task)
    -- 待确认和已确认会话都占用用户索引及全局心跳，退出时两处都要删除。
    call('DEL',key)
    call('ZREM',beats,u)
    -- 仅当确认过且确实从成员表移除了该用户时，才清理房内排序并处理离房事件。
    if active and call('HDEL',p..'members',u)==1 then
        call('ZREM',p..'order',u)
        call('ZREM',p..'deadlines',u)
        -- 退出、切房、顶号和心跳清理共用此处，最后一人离开才移出在线列表。
        if call('HLEN',p..'members')==0 then
            call('ZREM',onlineRooms,r)
            call('DEL',p..'deadlines')
        end
        -- 解散时已经发布整房事件，不能再为每位成员重复广播离房。
        if not closingRoom then emit(r,u,'ROOM_MEMBER_LEFT') end
    end
    return task
end
