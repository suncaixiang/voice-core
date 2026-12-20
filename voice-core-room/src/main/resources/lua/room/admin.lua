-- 房间管理员变更后，核实当前角色并广播对应事件。管理员名单由调用方提前更新。
-- KEYS[1] 是房间键前缀。ARGV[1..4] 是广播频道、房间号、目标用户号和变更后的角色。
-- 房间已解散返回 closed，管理员缓存未就绪或需要补发返回 busy，已广播或过时通知被忽略均返回 ok。

-- @include shared/context.lua
local room, uid, role = unpack(ARGV, 2)
-- @include shared/emit.lua
local p = prefix(room)
-- 解散后的房间不再发角色事件。ready 缺失时无法判断是否为管理员，应等待缓存恢复。
if call('EXISTS',p..'closed')==1 then return 'closed' end
if call('SISMEMBER',p..'admins','ready')==0 then return 'busy' end
-- 左边判断当前是否在管理员集合，右边判断本次通知是否为任命。两者不符说明通知已过时。
if (call('SISMEMBER',p..'admins',uid)==1) ~= (role=='ADMIN') then return 'ok' end
-- 只有名单与变更结果一致时，才递增事件版本并通知客户端刷新身份。
local receivers=emit(room,uid,role=='ADMIN' and 'ROOM_ADMIN_ADDED' or 'ROOM_ADMIN_REMOVED',role)
-- 仍有成员但没有订阅者时保留数据库待办，等待下一次补偿。
if receivers==0 and call('HLEN',p..'members')>0 then return 'busy' end
return 'ok'
