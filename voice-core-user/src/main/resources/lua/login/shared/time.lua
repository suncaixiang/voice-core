-- App 登录脚本的时间转换工具。nstr 用于保存绝对毫秒时间戳，px 用于设置相对有效期。
-- 两个函数只转换数值，不读取 Redis，也不改变任何键的有效期。

local function nstr(n)
  -- 时间戳需要由 Java 按长整数读取，固定输出十进制整数字符串，避免科学计数法。
  return string.format('%.0f', n)
end

local function px(n)
  -- PX 要求正整数毫秒。先舍去小数，再把不足 1 毫秒的值限制为 1，避免写入非法过期时间。
  n = math.floor(n)
  if n < 1 then n = 1 end
  return n
end
