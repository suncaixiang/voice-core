-- 连接登记、心跳、断开和清理共用的时间函数。各服务按同一个 Redis 时钟判断是否在线。
-- nstr 返回整数形式的字符串，now_ms 返回当前毫秒时间戳。

local function nstr(n)
  -- 分数查询边界和返回给 Java 的截止时间都用十进制字符串，避免科学计数法。
  return string.format('%.0f', n)
end

local function now_ms()
  -- TIME 的第 1 项为秒，第 2 项为微秒。把微秒换算成毫秒并舍去不足 1 毫秒的部分。
  local t = redis.call('TIME')
  return tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
end
