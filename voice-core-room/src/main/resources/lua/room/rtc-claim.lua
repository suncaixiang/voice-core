-- 按完整任务标识领取旧 RTC UID 的撤权任务，避免普通批次和即时拉黑重复调用。
-- KEYS[1] 撤权有序集合。ARGV[1] 是 revoke:房号:旧UID:离房毫秒，ARGV[2] 是有效期含余量（毫秒）。
-- 返回 1 表示已领取，0 表示其他线程已处理或尚未到期，-1 表示自然过期已清理。
local due = redis.call('ZSCORE',KEYS[1],ARGV[1])
if not due then return 0 end
-- 入队、过期和租约都以 Redis 为准，避免应用节点时钟差异造成提前撤权或重复领取。
local clock = redis.call('TIME')
local now = clock[1]*1000 + math.floor(clock[2]/1000)
if tonumber(due)>now then return 0 end
local left = tonumber(string.match(ARGV[1],':(%d+)$'))
if left and left+tonumber(ARGV[2])<now then
    redis.call('ZREM',KEYS[1],ARGV[1])
    return -1
end
-- 远端成功才移除任务。进程中断或超时后其他实例可重新竞争同一任务。
redis.call('ZADD',KEYS[1],now+10000,ARGV[1])
return 1
