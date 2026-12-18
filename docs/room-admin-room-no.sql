-- 先备份并暂停管理员写入及房间解散。已有 room_no 和 created_at 的表直接执行第二步。
-- 第一步：仅适用于已有 room_id 的旧表。
-- 先单独执行下列检查。若有结果，先修复无对应房间的记录，禁止继续。
SELECT a.id, a.room_id, a.user_id
FROM room_admin a LEFT JOIN room_info r ON r.id = a.room_id
WHERE r.room_no IS NULL;

-- 检查通过后按顺序执行，遇到错误立即停止。MySQL DDL 会隐式提交。
ALTER TABLE room_admin ADD COLUMN room_no CHAR(7) NULL COMMENT '7 位房间号' AFTER id;
UPDATE room_admin a INNER JOIN room_info r ON r.id = a.room_id
SET a.room_no = r.room_no;

-- 以下结果必须为 0，确认后再切换唯一键并移除旧字段。
SELECT COUNT(*) AS unmatched
FROM room_admin a LEFT JOIN room_info r ON r.id = a.room_id
WHERE a.room_no IS NULL OR r.room_no IS NULL OR a.room_no <> r.room_no;

ALTER TABLE room_admin
  MODIFY room_no CHAR(7) NOT NULL COMMENT '7 位房间号',
  DROP INDEX uk_room_user,
  ADD UNIQUE KEY uk_room_user (room_no, user_id),
  DROP COLUMN room_id;

-- 第二步：仅适用于仍有 created_at 的旧表。保留原创建时间，历史记录的更新时间初始化为创建时间。
ALTER TABLE room_admin
  MODIFY COLUMN id BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键',
  MODIFY COLUMN room_no CHAR(7)  NOT NULL COMMENT '7 位房间号',
  MODIFY COLUMN user_id CHAR(8)  NOT NULL COMMENT '管理员，8 位用户号',
  MODIFY COLUMN created_by CHAR(8)  NOT NULL COMMENT '设置管理员的房主，8 位用户号',
  CHANGE COLUMN created_at created DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，UTC+3',
  ADD COLUMN modified DATETIME NULL COMMENT '更新时间，UTC+3' AFTER created,
  COMMENT = '房间管理员';
UPDATE room_admin SET modified = created WHERE modified IS NULL;
ALTER TABLE room_admin
  MODIFY COLUMN modified DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3';
