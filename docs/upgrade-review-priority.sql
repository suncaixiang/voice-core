-- MySQL 8，存量业务库 voice。先备份、暂停换图及审核写入，包括 App 的机审补偿任务。
-- 已按新版 media.sql 和 user-setting.sql 初始化的库跳过本文件。同一连接分段执行。
-- 1. 确认库、时区和设置行。设置行必须恰好一条，已存在的列或索引不要重复添加。
SELECT DATABASE() AS selected_database, @@session.time_zone AS session_time_zone;
SELECT COUNT(*) AS settings_found FROM user_setting WHERE id = 1;
SET SESSION time_zone = '+03:00';

ALTER TABLE user_setting
  ADD COLUMN default_room_cover_key VARCHAR(128) NULL COMMENT '默认房间封面对象键，待审和拒绝时显示' AFTER default_moment_key;
ALTER TABLE media_change_request
  ADD COLUMN review_id BIGINT NULL COMMENT '本次换图绑定的审核单，旧的已结束申请可为空' AFTER resource_id,
  ADD UNIQUE KEY uk_change_review (review_id);

-- 2. 只处理各资源最新一张人工待审单。已人工定案的资源不改，取消后重提的旧审核单不再关联。
CREATE TEMPORARY TABLE tmp_voice_review_current AS
SELECT r.id AS review_id, r.resource_id, r.scene, r.object_key, r.machine_status
FROM media_review_record r
JOIN media_resource p ON p.id = r.resource_id AND p.scene = r.scene AND p.object_key = r.object_key
WHERE r.human_status = 'PENDING'
  AND r.scene IN ('AVATAR', 'BACKGROUND', 'MOMENT', 'ROOM_COVER')
  AND NOT EXISTS (SELECT 1 FROM media_review_record newer
                  WHERE newer.resource_id = r.resource_id AND newer.id > r.id);
ALTER TABLE tmp_voice_review_current ADD PRIMARY KEY (resource_id);

-- 旧版机审拒绝会提前关闭申请，仅恢复同一账号同一场景最后一次仍有效的申请。
-- 已取消、已有后续申请或人工已定案的旧图不重新公开。异常的一图多份申请会被唯一索引挡住。
START TRANSACTION;
UPDATE media_change_request c
JOIN tmp_voice_review_current r ON r.resource_id = c.resource_id AND r.scene = c.scene AND r.object_key = c.object_key
LEFT JOIN media_change_request later ON later.user_id = c.user_id AND later.scene = c.scene AND later.id > c.id
SET c.review_id = r.review_id, c.status = 'REVIEWING'
WHERE c.scene IN ('AVATAR', 'BACKGROUND') AND c.review_id IS NULL AND later.id IS NULL
  AND (c.status = 'REVIEWING' OR (c.status = 'REJECTED' AND r.machine_status = 'REJECT'));

-- 结果须为零。非零时执行 ROLLBACK，核对历史重复申请、缺失审核单或账号，再重新回填。
SELECT COUNT(*) AS unmatched_requests
FROM media_change_request c LEFT JOIN user_account a ON a.user_id = c.user_id
WHERE c.status = 'REVIEWING' AND (c.review_id IS NULL OR a.id IS NULL);

-- 3. 旧版机审通过只记结果，按新规则同步资源和展示字段。待审和机审不可用继续保留默认图。
UPDATE media_resource p
JOIN tmp_voice_review_current r ON r.resource_id = p.id
LEFT JOIN media_change_request c ON c.review_id = r.review_id AND c.status = 'REVIEWING'
SET p.status = CASE r.machine_status WHEN 'PASS' THEN 'PASSED' WHEN 'REJECT' THEN 'REJECTED' ELSE 'REVIEWING' END
WHERE (r.scene IN ('MOMENT', 'ROOM_COVER') OR c.id IS NOT NULL)
  AND p.status IN ('REVIEWING', 'PASSED', 'REJECTED');

UPDATE user_account a
JOIN media_change_request c ON c.user_id = a.user_id AND c.scene = 'AVATAR' AND c.status = 'REVIEWING'
JOIN tmp_voice_review_current r ON r.review_id = c.review_id AND r.resource_id = c.resource_id
JOIN user_setting s ON s.id = 1
SET a.avatar_key = CASE WHEN r.machine_status = 'PASS' THEN c.object_key
                        WHEN a.gender = 'MALE' THEN s.default_avatar_male_key
                        WHEN a.gender = 'FEMALE' THEN s.default_avatar_female_key
                        ELSE s.default_avatar_undisclosed_key END
WHERE c.review_id IS NOT NULL;

UPDATE user_account a
JOIN media_change_request c ON c.user_id = a.user_id AND c.scene = 'BACKGROUND' AND c.status = 'REVIEWING'
JOIN tmp_voice_review_current r ON r.review_id = c.review_id AND r.resource_id = c.resource_id
JOIN user_setting s ON s.id = 1
SET a.background_key = IF(r.machine_status = 'PASS', c.object_key, s.default_background_key)
WHERE c.review_id IS NOT NULL;

UPDATE user_moment_image i JOIN tmp_voice_review_current r ON r.resource_id = i.resource_id
SET i.status = IF(r.machine_status = 'PASS', 'PASSED', 'REJECTED')
WHERE r.scene = 'MOMENT' AND r.machine_status IN ('PASS', 'REJECT') AND i.status = 'PENDING';

-- 只有本次涉及且全部单图都有结论的待审动态可进入广场，已删除的动态不恢复。
UPDATE user_moment m
JOIN user_moment_image i ON i.moment_id = m.id
JOIN tmp_voice_review_current r ON r.resource_id = i.resource_id
SET m.status = 'COMPLETED'
WHERE r.scene = 'MOMENT' AND m.status = 'PENDING'
  AND NOT EXISTS (SELECT 1 FROM user_moment_image pending WHERE pending.moment_id = m.id AND pending.status = 'PENDING');

-- 核对无异常再提交。DDL 已单独提交，回滚数据后不要重放第一段。
COMMIT;
DROP TEMPORARY TABLE tmp_voice_review_current;
