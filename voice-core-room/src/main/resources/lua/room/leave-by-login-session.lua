-- 清理指定登录关联的待确认申请或已确认成员。供游客转正、退出登录及顶号共用，不撤销登录凭证。
-- KEYS[1] 是房间键前缀。ARGV[1..3] 是广播频道、用户号、待清理的登录编号。
-- 无论已清理还是因登录不匹配而跳过，均返回 ok，允许重复通知。

-- @include shared/context.lua
local uid, login = unpack(ARGV, 2)
-- @include shared/emit.lua
-- @include shared/remove-member.lua
local key = index(uid)
-- 必须提供非空的登录编号并匹配用户的当前房间记录。匹配后由 leave 处理心跳、名单和声网撤权。
if login~='' and call('HGET',key,'login')==login then leave(uid) end
return 'ok'
