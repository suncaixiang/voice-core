-- 踢出本房已确认的指定会话。KEYS[1] 房间键前缀，ARGV[1] 房间广播频道。
-- ARGV[2..5] 房间号、操作人、操作人登录编号和房间会话号。
-- ARGV[6..9] 目标用户号、目标原会话号、个人频道、踢出事件名。成功返回已入队的声网撤权任务。
-- @include shared/context.lua
-- @include shared/emit.lua
-- @include shared/remove-member.lua
local room,actor,login,actorSid,uid,sid,direct,event = unpack(ARGV,2)
local p = prefix(room)
if call('EXISTS',p..'closed')==1 then return 'closed' end

-- 角色由房间行锁保护，切房、重新进房及心跳超时则需要在本次写入前原子复核。
local function active(user,expected)
    local current,session,joined = unpack(call('HMGET',index(user),'room','sid','joined'))
    if current~=room or session~=expected or not joined then return false end
    if tonumber(call('ZSCORE',beats,user) or '0')<=now then return false end
    local member = call('HGET',p..'members',user)
    return member and cjson.decode(member).sessionId==expected
end
if not active(actor,actorSid) or call('HGET',index(actor),'login')~=login then return 'invalid' end
if not active(uid,sid) then return 'target-unavailable' end

-- 按 Redis 时间计算 UTC+3 次日零点，计数和所有档位的冷却都不能超过这个截止时间。
local scope = p..'kick:'..uid
local countKey = scope..':count'
local untilMidnight = 86400000 - (now + 10800000) % 86400000
local count = call('INCR',countKey)
call('PEXPIRE',countKey,untilMidnight)
local durations = {180000,1800000,10800000}
-- 前三次取固定时长与当日剩余时间的较小值，第四次起仅限制当日剩余时间。
local ttl = math.min(durations[count] or untilMidnight, untilMidnight)
call('SET',scope..':lock','1','PX',ttl)

-- 共用离房广播和旧 RTC 编号撤权队列，只有目标本人能收到原会话号及冷却秒数。
local task = leave(uid)
local frame = {eventType=event,roomNo=room,data={sessionId=sid,retryAfterSeconds=math.ceil(ttl/1000)}}
call('PUBLISH',direct,uid..'|'..cjson.encode(frame))
return task
