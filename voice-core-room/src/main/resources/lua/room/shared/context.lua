-- 房间成员脚本的公共变量和键名函数。入口展开此片段后可直接使用 call、beats、prefix 和 index 等名称。
-- KEYS[1] 是带 {rooms} 哈希标签的公共前缀。跨房切换时，新旧房间的键由同一个脚本处理。
-- ARGV[1] 是广播频道。其余业务参数由各入口从 ARGV[2] 开始读取。

-- call 是 redis.call 的简写，后续片段用它执行 Redis 命令。
local call = redis.call
local base = KEYS[1]
local channel = ARGV[1]
-- 全局心跳集合以用户号为成员，分数是待确认或已进房会话的截止毫秒。
local beats = base .. 'heartbeat'
-- 只索引有人在房的房间。分数相同，按七位房间号做字典序游标查询。
local onlineRooms = base .. 'online'
-- 按房间号拼接成员名单、角色和排序等键的共同前缀，保留房间号的前导零。
local function prefix(r) return base .. r .. ':' end
-- 按用户号找到唯一的当前房间会话，切房时据此定位原来的房间。
local function index(u) return base .. 'user:' .. u end
