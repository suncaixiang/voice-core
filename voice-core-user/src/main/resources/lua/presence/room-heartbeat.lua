-- 全站心跳发现已确认进房后，尝试延长当前登录的房间会话。
-- KEYS[1] 是房间键前缀。ARGV[1..3] 是用户号、登录编号、房间成员有效期（毫秒）。
-- 固定返回 1 表示脚本执行完毕。校验失败时跳过写入，全站在线状态仍然有效。

local key = KEYS[1] .. 'user:' .. ARGV[1]
local beats = KEYS[1] .. 'heartbeat'
-- 全站心跳到本次执行之间可能已切房或退出，需要重新校验。
local state = redis.call('HMGET', key, 'login', 'joined', 'room')
-- state 依次为登录编号、确认进房时间和房间号。待确认的申请不能靠心跳一直占用会话。
if state[1] == ARGV[2] and state[2] then
    local t = redis.call('TIME')
    local now = t[1]*1000 + math.floor(t[2]/1000)
    local room = state[3]
    -- 房间已关闭或心跳截止时间已到时都不能续期。即使清理任务还没执行，过期成员也不能恢复。
    if room and redis.call('HEXISTS',KEYS[1]..room..':info','closed') == 0
        and tonumber(redis.call('ZSCORE',beats,ARGV[1]) or '0') > now then
        -- 与进房确认使用同一个截止时间，旧连接升级后也能通过有效心跳补齐索引。
        local deadline = now+tonumber(ARGV[3])
        -- 全局心跳供超时清理，房内截止时间供在线人数统计。两边必须使用同一个时间。
        redis.call('ZADD',beats,deadline,ARGV[1])
        redis.call('ZADD',KEYS[1]..room..':deadlines',deadline,ARGV[1])
        -- NX 只补录缺失的在线房间。所有房间分数相同，列表才能按房间号的字典序翻页。
        redis.call('ZADD',KEYS[1]..'online','NX',0,room)
    end
end
return 1
