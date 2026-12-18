-- 已有 room_info 表先执行一次。现有公开房从版本 0 开始。
ALTER TABLE room_info
  ADD COLUMN password_version BIGINT NOT NULL DEFAULT 0 COMMENT '房间密码授权版本' AFTER password_hash,
  MODIFY COLUMN password_hash VARCHAR(72) NULL COMMENT '房间密码摘要，公开房为空',
  MODIFY COLUMN access_type VARCHAR(16) NOT NULL COMMENT 'OPEN公开、PASSWORD密码房';
