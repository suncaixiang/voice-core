-- 多个实例同时找到同一条声网撤权任务时，原子地检查并领取任务。
-- KEYS[1] 是撤权任务有序集合，ARGV[1] 是完整任务标识，ARGV[2] 是本次领取时间（毫秒）。
-- 返回 1 时由当前实例调用声网。返回 0 表示已移除或尚未到下次领取时间。

-- 分数是允许下一次领取的最早时间。其他实例可能已处理或刚刚领取，必须在写入前复查。
local due = redis.call('ZSCORE',KEYS[1],ARGV[1])
if not due or tonumber(due)>tonumber(ARGV[2]) then return 0 end
-- 将下次可领取时间推迟 10 秒。Java 在撤权成功后移除任务，失败或进程中断时其他实例可再次领取。
redis.call('ZADD',KEYS[1],tonumber(ARGV[2])+10000,ARGV[1])
return 1
