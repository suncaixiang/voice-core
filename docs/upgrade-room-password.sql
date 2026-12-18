-- 仅适用于密码摘要或准入方式字段定义不符的旧房间表。
ALTER TABLE room_info
  MODIFY COLUMN password_hash VARCHAR(72) NULL COMMENT '房间密码摘要，公开房为空',
  MODIFY COLUMN access_type VARCHAR(16) NOT NULL COMMENT 'OPEN公开、PASSWORD密码房';
