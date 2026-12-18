-- 登录失效后，清理该次登录名下的房间会话。适用于退出、顶号等场景。
-- KEYS[1] 是房间键前缀。ARGV[1..3] 是广播频道、用户号、失效的登录编号。
-- 无论已清理还是因登录不匹配而跳过，均返回 ok，允许重复通知。

-- @include shared/context.lua
local uid, login = unpack(ARGV, 2)
-- @include shared/emit.lua
-- @include shared/remove-member.lua
local key = index(uid)
-- 必须提供非空的旧登录编号并匹配用户的当前房间记录。匹配后由 leave 处理心跳、名单和声网撤权。
if login~='' and call('HGET',key,'login')==login then leave(uid) end
return 'ok'
