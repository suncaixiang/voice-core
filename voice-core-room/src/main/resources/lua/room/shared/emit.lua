-- 房间成员、角色或解散状态变化后，向 context 中的 channel 频道发布一条事件。
-- r 是房间号，u 是目标用户号（解散时为空串），event 是事件类型，identity 是可选的房间角色。
-- 调用方负责先更新状态，再调用 emit。返回订阅数，供需要可靠补偿的角色通知判断。

-- 由脚本决定的成员变更和旧任务撤权共用这些事件名，测试核对与 RoomEventType 一致。
local ROOM_MEMBER_JOINED = 'ROOM_MEMBER_JOINED'
local ROOM_MEMBER_LEFT = 'ROOM_MEMBER_LEFT'
local ROOM_DISSOLVED = 'ROOM_DISSOLVED'
local ROOM_ADMIN_ADDED = 'ROOM_ADMIN_ADDED'
local ROOM_ADMIN_REMOVED = 'ROOM_ADMIN_REMOVED'

local function emit(r, u, event, identity)
    local p = prefix(r)
    -- 按变更后的成员表计算人数，尚未确认的申请不计入。未传角色时 JSON 中省略 roomRole。
    local data = {userId=u, onlineCount=call('HLEN',p..'members'),roomRole=identity}
    -- 同一房间每发一条事件递增一次版本号，接收方据此识别重复事件或漏掉的版本。
    -- 管理员变更在清除名单时已推进游标，补发只推进广播版本。
    if event~=ROOM_ADMIN_ADDED and event~=ROOM_ADMIN_REMOVED then
        call('INCR',p..'memberVersion')
    end
    local frame = cjson.encode({eventType=event, roomNo=r,
        version=call('INCR',p..'version'), data=data})
    -- 通过共享频道发送一次，由各 WebSocket 实例向本机匹配的连接转发。
    return call('PUBLISH',channel,frame)
end
