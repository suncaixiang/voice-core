-- 存量 voice 库在切换 App 和运营后台时暂停评论、回复和删评写入，全部批次核验完成后恢复。
-- 在同一连接中按动态主键设置本批起止值（含边界），例如 SET @start_id = 1, @end_id = 10000;
-- 各批覆盖全部存量动态。按正常记录重算，重复执行不会累加，保留动态原更新时间。
UPDATE user_moment m
SET comment_count = (
    SELECT COUNT(*) FROM user_moment_comment c
    WHERE c.moment_id = m.id AND c.status = 'NORMAL'
), modified = m.modified
WHERE m.id BETWEEN @start_id AND @end_id;

-- 本批应无差异。没有正常评论的动态应为零。
SELECT m.id, m.comment_count, COUNT(c.id) AS expected_count
FROM user_moment m
LEFT JOIN user_moment_comment c ON c.moment_id = m.id AND c.status = 'NORMAL'
WHERE m.id BETWEEN @start_id AND @end_id
GROUP BY m.id, m.comment_count
HAVING m.comment_count <> COUNT(c.id);
