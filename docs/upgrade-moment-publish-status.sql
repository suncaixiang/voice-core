-- 业务库按动态主键分批执行，起止编号由执行方指定；历史修复不推送通知。
UPDATE user_moment m
SET m.status = 'FAILED', m.modified = DATE_ADD(UTC_TIMESTAMP(), INTERVAL 3 HOUR)
WHERE m.id BETWEEN @start_id AND @end_id
  AND m.status = 'COMPLETED' AND m.image_count > 0
  AND (m.content IS NULL OR TRIM(m.content) = '')
  AND m.image_count = (SELECT COUNT(*) FROM user_moment_image i
                       WHERE i.moment_id = m.id AND i.status = 'REJECTED')
  AND NOT EXISTS (SELECT 1 FROM user_moment_image i
                  WHERE i.moment_id = m.id AND i.status <> 'REJECTED');
