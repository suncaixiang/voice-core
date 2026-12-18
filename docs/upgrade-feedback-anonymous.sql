-- 业务库 voice 存量反馈表升级，保留历史记录的提交人。
ALTER TABLE user_feedback
  MODIFY COLUMN user_id CHAR(8) NULL COMMENT '提交人用户号，未登录提交时为空';
