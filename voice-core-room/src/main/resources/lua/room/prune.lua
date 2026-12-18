-- 在线房间列表读到人数为零的房间时，复核并清除遗留索引。
-- KEYS[1] 是房间键前缀，ARGV 中每一项都是候选房间号。处理完返回 ok。

local base = KEYS[1]
for _,room in ipairs(ARGV) do
    local prefix = base .. room .. ':'
    -- 查询预览后可能已有新成员加入。只有正式成员表仍为空才清理，不能仅凭有效心跳数为零就删。
    if redis.call('HLEN',prefix .. 'members') == 0 then
        -- 同时移出全站在线房间列表并删除该房间的成员截止时间集合，保留房间基本信息。
        redis.call('ZREM',base .. 'online',room)
        redis.call('DEL',prefix .. 'deadlines')
    end
end
return 'ok'
