-- 强制退出拉黑当时的会话，解除关系后仍需清理旧会话，但不能伤及重新加入的会话。
-- KEYS[1] 房间键前缀。ARGV 依次为房间频道、房间号、用户号、个人频道、原角色、预期会话号。
-- @include shared/context.lua
-- @include shared/emit.lua
-- @include shared/remove-member.lua
local room,uid,direct,role,expected = unpack(ARGV,2)
-- 缓存由黑名单服务维护。补偿任务永远不写黑名单，以免恢复已解除的关系。
local current,sid = unpack(call('HMGET',index(uid),'room','sid'))
if current~=room or sid~=expected then return '' end
-- 只在旧会话仍在时通知撤权。重复执行时会话已消失，不重复广播。
if role=='ADMIN' then emit(room,uid,'ROOM_ADMIN_REMOVED','MEMBER') end
-- 共用离房清理，移除在线索引和心跳、加入声网撤权队列、广播离房。
local task = leave(uid)
-- 用户端只关闭收到通知的指定会话。
local frame = {eventType='ROOM_BLACKLISTED',roomNo=room,data={sessionId=sid}}
call('PUBLISH',direct,uid..'|'..cjson.encode(frame))
-- 返回原会话对应的撤权任务键，应用线程优先领取；已处理则返回空串。
return task
