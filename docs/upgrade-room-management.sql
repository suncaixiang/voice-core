-- 已有 room_info 时执行一次。新装直接使用 room.sql，不重复执行本文件。
ALTER TABLE room_info
  MODIFY COLUMN room_name TEXT NOT NULL COMMENT '房间名称，4至30个可见字符，支持组合表情',
  MODIFY COLUMN introduction TEXT NULL COMMENT '房间简介，最多200个可见字符',
  MODIFY COLUMN announcement TEXT NULL COMMENT '房间公告，最多300个可见字符',
  ADD INDEX idx_room_cover_key (cover_key);

CREATE TABLE IF NOT EXISTS room_blacklist (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  room_no CHAR(7) NOT NULL COMMENT '房间号',
  user_id CHAR(8) NOT NULL COMMENT '被拉黑用户号',
  operator_user_id CHAR(8) NOT NULL COMMENT '操作用户号',
  created DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  modified DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (id),
  UNIQUE KEY uk_room_user (room_no,user_id),
  KEY idx_room_id (room_no,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='房间黑名单';

CREATE TABLE IF NOT EXISTS room_operation_log (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  room_no CHAR(7) NOT NULL COMMENT '房间号',
  operator_type VARCHAR(16) NOT NULL COMMENT '操作来源',
  operator_user_id CHAR(8) NULL COMMENT '操作用户号',
  operator_admin_id BIGINT NULL COMMENT '后台账号主键',
  operator_role VARCHAR(16) NULL COMMENT '操作时的角色',
  operation_type VARCHAR(32) NOT NULL COMMENT '操作类型',
  before_data JSON NULL COMMENT '修改前数据',
  after_data JSON NULL COMMENT '修改后数据',
  created DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  modified DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (id),
  KEY idx_room_id (room_no,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='房间操作记录';

CREATE TABLE IF NOT EXISTS room_event_task (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '任务主键',
  room_no CHAR(7) NOT NULL COMMENT '房间号',
  event_type VARCHAR(32) NOT NULL COMMENT 'ROOM_INFO_CHANGED 资料，ROOM_ADMIN_ADDED/ROOM_ADMIN_REMOVED 角色，ROOM_BLACKLISTED 原会话清理',
  changed_fields VARCHAR(255) NULL COMMENT '需重新读取的公开字段名，逗号分隔',
  user_id CHAR(8) NULL COMMENT '角色变更或原会话清理的目标用户号',
  session_digest CHAR(64) NULL COMMENT '原房间会话的 SHA-256 摘要',
  former_admin TINYINT NOT NULL DEFAULT 0 COMMENT '旧版清理任务是否同时通知撤销管理员',
  retry_at DATETIME NOT NULL COMMENT '最早补偿时间，UTC+3',
  created DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，UTC+3',
  modified DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  KEY idx_retry (retry_at,id),
  KEY idx_room_user (room_no,user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='房间事件任务，处理成功后删除';
