-- 存量 voice 库先确认已升级个人黑名单。建表后按 user-friend.md 停写、分批回填并核验。
-- 仅建表，不改动任何已有关注、统计、红点和流水。
CREATE TABLE IF NOT EXISTS user_friend (
  id              BIGINT   NOT NULL AUTO_INCREMENT COMMENT '存储主键，不用于好友分页',
  user_id         CHAR(8)  NOT NULL COMMENT '名单所属用户的8位用户号',
  friend_user_id  CHAR(8)  NOT NULL COMMENT '好友的8位用户号',
  friend_at       DATETIME NOT NULL COMMENT '双方关注时间的较晚值，UTC+3',
  sort_follow_id  BIGINT   NOT NULL COMMENT '双方关注主键的较大值，兼容原好友游标',
  created         DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '本行创建时间，UTC+3',
  modified        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '本行更新时间，UTC+3',
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_friend (user_id, friend_user_id),
  KEY idx_user_friend_page (user_id, friend_at, sort_follow_id),
  KEY idx_friend_user (friend_user_id),
  CONSTRAINT chk_user_friend_distinct CHECK (user_id <> friend_user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '有效互关好友，每对好友按双方视角各存一行';
