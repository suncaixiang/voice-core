-- 用户主动退房或取消待确认申请时，仅清理请求对应的房间会话。
-- KEYS[1] 是房间键前缀。ARGV[1..5] 是广播频道、房间号、用户号、登录编号、房间会话编号。
-- 返回 ok 表示退出请求已处理。会话已不存在或已更换时不重复清理。

-- @include shared/context.lua
local room, uid, login, sid = unpack(ARGV, 2)
-- @include shared/emit.lua
-- @include shared/remove-member.lua
local key = index(uid)
-- 旧会话迟到的退出不能删除新会话。
local state = call('HMGET',key,'room','login','sid')
-- 只比对房间号还不够。同一设备退出后又进同一房间时，只有 sid 能区分新旧申请。
if state[1]==room and state[2]==login and state[3]==sid then leave(uid) end
return 'ok'
