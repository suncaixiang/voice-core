-- 按 WebSocket 本机路由续期当前登录已确认的房间会话。
-- KEYS[1] 是房间键前缀。ARGV[1..4] 是用户号、登录编号、房间成员有效期（毫秒）和预期房间号。
-- 返回 1 表示房间续期成功，未进房、已关闭、拉黑或会话过期返回 0，黑名单未加载返回 -1。

local key = KEYS[1] .. 'user:' .. ARGV[1]
local beats = KEYS[1] .. 'heartbeat'
-- 读取路由后可能已切房或退出，旧房间的心跳不能给新房间续期。
local state = redis.call('HMGET', key, 'login', 'joined', 'room')
-- state 依次为登录编号、确认进房时间和房间号。待确认的申请不能靠心跳一直占用会话。
if state[1] == ARGV[2] and state[2] and state[3] == ARGV[4] then
    local t = redis.call('TIME')
    local now = t[1]*1000 + math.floor(t[2]/1000)
    local room = state[3]
    -- 房间已关闭或心跳截止时间已到时都不能续期。即使清理任务还没执行，过期成员也不能恢复。
    if redis.call('EXISTS',KEYS[1]..room..':closed') == 0
        and tonumber(redis.call('ZSCORE',beats,ARGV[1]) or '0') > now then
        -- 拉黑后即便清理任务尚未执行也不再续期。-1 通知调用方回填后重试。
        local blacklist = KEYS[1]..room..':blacklist'
        if redis.call('SISMEMBER',blacklist,'ready')==0 then return -1 end
        if redis.call('SISMEMBER',blacklist,ARGV[1])==1 then return 0 end
        -- 只检查房主主动拉黑的方向，不向成员暴露个人拉黑原因。
        if redis.call('SISMEMBER',blacklist,'owner:'..ARGV[1])==1 then return 0 end
        -- 与进房确认使用同一个截止时间，旧连接升级后也能通过有效心跳补齐索引。
        local deadline = now+tonumber(ARGV[3])
        -- 全局心跳供超时清理，房内截止时间供在线人数统计。两边必须使用同一个时间。
        redis.call('ZADD',beats,deadline,ARGV[1])
        redis.call('ZADD',KEYS[1]..room..':deadlines',deadline,ARGV[1])
        -- NX 只补录缺失的在线房间。所有房间分数相同，列表才能按房间号的字典序翻页。
        redis.call('ZADD',KEYS[1]..'online','NX',0,room)
        return 1
    end
end
return 0
