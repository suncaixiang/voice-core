-- 仅适用于已有 media_resource.user_id 的业务库。先备份，确认旧版 App 和后台已停用后执行一次。
-- 已提交反馈继续从 user_feedback.attachments 读取，保留提交人、附件顺序和文件内容。
UPDATE media_resource
SET status = 'PASSED'
WHERE scene IN ('FEEDBACK', 'LOGIN_FEEDBACK') AND status = 'BOUND';

-- 仅移除媒体资源的上传账号，保留反馈表中的提交账号。
ALTER TABLE media_resource
  DROP COLUMN user_id,
  MODIFY COLUMN status VARCHAR(16) NOT NULL COMMENT 'UPLOADED已上传、REVIEWING审核中、PASSED通过或免审、REJECTED拒绝';
