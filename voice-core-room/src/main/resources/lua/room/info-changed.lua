-- KEYS[1] 房间键前缀。ARGV 为频道、房间号、仅包含公开字段的 JSON 变更内容、Java 枚举事件名。
-- 已关闭返回 0，有成员但无订阅者返回 -1 交给任务重试，成功返回房间事件序号。
local p = KEYS[1]..ARGV[2]..':'
if redis.call('EXISTS',p..'closed')==1 then return 0 end
-- 不使用 cjson 重编码资料，以保留空值、字符串与数字类型。
local version = redis.call('INCR',p..'version')
local frame = '{"eventType":'..cjson.encode(ARGV[4])..',"roomNo":'..cjson.encode(ARGV[2])..
    ',"version":'..version..',"data":'..ARGV[3]..'}'
local subscribers = redis.call('PUBLISH',ARGV[1],frame)
-- 无人收到时保留任务。版本缺口让恢复连接的客户端主动刷新资料。
if subscribers==0 and redis.call('HLEN',p..'members')>0 then return -1 end
return version
