-- 定时回收待确认超时或成员心跳已到期的房间会话。Java 先限量取候选，这里逐人复核。
-- KEYS[1] 是房间键前缀，ARGV[1] 是广播频道，ARGV[2] 起是本批候选用户号。
-- 处理完返回 ok，已续期或已被其他实例清理的用户直接跳过。

-- @include shared/context.lua
-- @include shared/emit.lua
-- @include shared/remove-member.lua
-- 批量选取后可能已有续期或切房，删除前再次核对到期时间。
for i=2,#ARGV do
    local u = ARGV[i]
    -- 心跳分数是当前会话的截止毫秒。只认执行时的分数，不能直接相信查询候选时的旧值。
    local deadline = call('ZSCORE',beats,u)
    -- 房间截止时间等于当前时间也算到期。revoke: 开头的是声网撤权任务，不能当成用户号处理。
    if deadline and tonumber(deadline)<=now and string.sub(u,1,7)~='revoke:' then
        -- 正常退出已移除心跳，仅用户索引缺失时补清残留。
        if not leave(u) then call('ZREM',beats,u) end
    end
end
return 'ok'
