-- 只读。按 user-friend.md 在同一连接设置本批首尾 8 位用户号。每个结果集最多展示 100 条差异。
SELECT @first_user_id AS first_user_id, @last_user_id AS last_user_id;

-- 回填前先检查无效的关注来源，避免把拉黑或注销用户错误地还原成好友。
SELECT f.follower_id, f.following_id, f.relation_status
FROM user_follow f
LEFT JOIN user_account a ON a.user_id = f.follower_id
LEFT JOIN user_account b ON b.user_id = f.following_id
WHERE f.follower_id BETWEEN @first_user_id AND @last_user_id
  AND (f.follower_id = f.following_id OR a.user_id IS NULL OR b.user_id IS NULL
       OR a.status = 'CANCELLED' OR b.status = 'CANCELLED'
       OR f.relation_status <> CASE WHEN EXISTS (
           SELECT 1 FROM user_blacklist x
           WHERE (x.user_id = f.follower_id AND x.target_user_id = f.following_id)
              OR (x.user_id = f.following_id AND x.target_user_id = f.follower_id)
       ) THEN 'BLOCKED' ELSE 'ACTIVE' END)
LIMIT 100;

-- 两个方向分别核对缺行、排序时间和同秒游标，不能只比较总行数。
SELECT f.follower_id, f.following_id, p.friend_at, p.sort_follow_id
FROM user_follow f
INNER JOIN user_follow r ON r.follower_id = f.following_id AND r.following_id = f.follower_id
LEFT JOIN user_friend p ON p.user_id = f.follower_id AND p.friend_user_id = f.following_id
WHERE f.follower_id BETWEEN @first_user_id AND @last_user_id
  AND f.relation_status = 'ACTIVE' AND r.relation_status = 'ACTIVE'
  AND (p.id IS NULL OR p.friend_at <> GREATEST(f.created, r.created) OR p.sort_follow_id <> GREATEST(f.id, r.id))
LIMIT 100;

-- 反查已失效却仍可见的好友，整轮回填完成后再核对反向记录。
SELECT p.user_id, p.friend_user_id
FROM user_friend p
LEFT JOIN user_follow f ON f.follower_id = p.user_id AND f.following_id = p.friend_user_id AND f.relation_status = 'ACTIVE'
LEFT JOIN user_follow r ON r.follower_id = p.friend_user_id AND r.following_id = p.user_id AND r.relation_status = 'ACTIVE'
LEFT JOIN user_friend q ON q.user_id = p.friend_user_id AND q.friend_user_id = p.user_id
WHERE p.user_id BETWEEN @first_user_id AND @last_user_id
  AND (f.id IS NULL OR r.id IS NULL OR q.id IS NULL)
LIMIT 100;

-- 核对统计快照。没有好友且没有统计行时沿用业务的零值语义。
SELECT a.user_id, COALESCE(s.friend_count, 0) AS stored_count, COUNT(p.id) AS actual_count
FROM user_account a
LEFT JOIN user_statistics s ON s.user_id = a.user_id
LEFT JOIN user_friend p ON p.user_id = a.user_id
WHERE a.user_id BETWEEN @first_user_id AND @last_user_id
GROUP BY a.user_id, s.friend_count
HAVING COALESCE(s.friend_count, 0) <> COUNT(p.id)
LIMIT 100;
