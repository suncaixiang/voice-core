-- 仅适用已执行旧版反馈双表脚本的 voice 库。
-- 备份后暂停旧版上传、提交和清理任务。使用 MySQL 8.0.14+，遇错立即停止。
-- 校验通过后旧表改名留作备份，不删除任何存储对象。
DROP PROCEDURE IF EXISTS migrate_voice_feedback_attachments;
DELIMITER $$
CREATE PROCEDURE migrate_voice_feedback_attachments()
BEGIN
  DECLARE EXIT HANDLER FOR SQLEXCEPTION
  BEGIN
    ROLLBACK;
    RESIGNAL;
  END;

  -- 旧表中已经绑定的附件必须有同一上传人的反馈，且每条最多三项。
  IF EXISTS (
    SELECT 1 FROM user_feedback_attachment a
    LEFT JOIN user_feedback f ON f.id = a.feedback_id AND f.user_id = a.user_id
    WHERE a.feedback_id IS NOT NULL AND (f.id IS NULL OR a.sort IS NULL)
  ) OR EXISTS (
    SELECT 1 FROM user_feedback_attachment WHERE feedback_id IS NOT NULL
    GROUP BY feedback_id HAVING COUNT(*) > 3
  ) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = '反馈附件归属或顺序异常，请先核对旧数据';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM information_schema.columns
    WHERE table_schema = DATABASE() AND table_name = 'user_feedback' AND column_name = 'attachments'
  ) THEN
    ALTER TABLE user_feedback ADD COLUMN attachments JSON NULL
      COMMENT '反馈附件对象键数组，按提交顺序排列，图片视频合计最多3个' AFTER whatsapp;
  END IF;

  START TRANSACTION;
  -- 保留上传时间和对象键，反馈附件统一登记为免审资源。
  INSERT INTO media_resource (scene, object_key, content_type, byte_size, status, created)
  SELECT 'FEEDBACK', a.object_key, a.content_type, a.byte_size, 'PASSED', a.created
  FROM user_feedback_attachment a;

  -- 使用有序窗口聚合，避免普通 JSON_ARRAYAGG 的返回顺序不确定。
  UPDATE user_feedback f
  JOIN (
    SELECT feedback_id, ROW_NUMBER() OVER (PARTITION BY feedback_id ORDER BY sort) AS rn,
           JSON_ARRAYAGG(object_key) OVER (
             PARTITION BY feedback_id ORDER BY sort ROWS BETWEEN UNBOUNDED PRECEDING AND UNBOUNDED FOLLOWING
           ) AS keys_json
    FROM user_feedback_attachment WHERE feedback_id IS NOT NULL
  ) a ON a.feedback_id = f.id AND a.rn = 1
  SET f.attachments = a.keys_json, f.modified = f.modified
  WHERE f.attachments IS NULL;

  -- 对照原始排序逐项核验，失败时反馈和资源同时回滚。
  IF EXISTS (
    SELECT 1 FROM user_feedback_attachment a JOIN user_feedback f ON f.id = a.feedback_id
    WHERE NOT (JSON_UNQUOTE(JSON_EXTRACT(f.attachments, CONCAT('$[', a.sort, ']'))) <=> a.object_key)
  ) THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = '反馈附件顺序不一致，已撤回数据迁移';
  END IF;
  COMMIT;
  RENAME TABLE user_feedback_attachment TO user_feedback_attachment_backup;
END$$
DELIMITER ;
CALL migrate_voice_feedback_attachments();
DROP PROCEDURE migrate_voice_feedback_attachments;
