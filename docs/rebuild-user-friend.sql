-- 停止关系写入后，在同一连接设置 @first_user_id、@last_user_id 为本批首尾 8 位用户号（含边界）。
-- 仅重建本批用户自己的名单，首次上线必须覆盖所有用户号。出错立即 ROLLBACK，禁止跳过错误继续提交。
BEGIN;

DELETE FROM user_friend WHERE user_id BETWEEN @first_user_id AND @last_user_id;

INSERT INTO user_friend (user_id, friend_user_id, friend_at, sort_follow_id)
SELECT f.follower_id, f.following_id, GREATEST(f.created, r.created), GREATEST(f.id, r.id)
FROM user_follow f
INNER JOIN user_follow r ON r.follower_id = f.following_id AND r.following_id = f.follower_id
WHERE f.follower_id BETWEEN @first_user_id AND @last_user_id
  AND f.follower_id <> f.following_id
  AND f.relation_status = 'ACTIVE' AND r.relation_status = 'ACTIVE';

COMMIT;
