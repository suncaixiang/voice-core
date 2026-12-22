-- 关注、统计、红点和最小 Outbox。手工在 voice 库执行。启动时不建表。
-- 业务时区 GMT+3，与现有 SQL 注释里的 UTC+3 相同。
-- 关联列一律存 8 位用户号 user_account.user_id，不用账号主键。

DROP TABLE IF EXISTS biz_outbox;
DROP TABLE IF EXISTS user_red_dot;
DROP TABLE IF EXISTS user_statistics;
DROP TABLE IF EXISTS user_follow_record;
DROP TABLE IF EXISTS user_follow;

CREATE TABLE IF NOT EXISTS user_follow (
  id            BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
  follower_id   CHAR(8)     NOT NULL COMMENT '关注人，8 位用户号',
  following_id  CHAR(8)     NOT NULL COMMENT '被关注人，8 位用户号',
  created       DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '关注时间，UTC+3',
  PRIMARY KEY (id),
  UNIQUE KEY uk_follower_following (follower_id, following_id),
  KEY idx_follower_time (follower_id, created, id),
  KEY idx_following_time (following_id, created, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '用户关注。取消关注物理删除。互相关注即好友';

CREATE TABLE IF NOT EXISTS user_follow_record (
  id            BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
  follower_id   CHAR(8)     NOT NULL COMMENT '关注人，8 位用户号',
  following_id  CHAR(8)     NOT NULL COMMENT '被关注人，8 位用户号',
  record_type   VARCHAR(16) NOT NULL COMMENT 'FOLLOW关注、UNFOLLOW取关',
  created       DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '写入时间，UTC+3',
  PRIMARY KEY (id),
  KEY idx_follower_id (follower_id, id),
  KEY idx_following_id (following_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '关注、取关流水。数量和红点在关注、取关事务里同步写入';

CREATE TABLE IF NOT EXISTS user_statistics (
  id               BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
  user_id          CHAR(8)     NOT NULL COMMENT '8 位用户号',
  following_count  INT         NOT NULL DEFAULT 0 COMMENT '关注数，非负',
  follower_count   BIGINT      NOT NULL DEFAULT 0 COMMENT '粉丝数，非负',
  friend_count     INT         NOT NULL DEFAULT 0 COMMENT '好友数，互相关注，非负',
  modified         DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_id (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '用户关注统计。注册时插入 0 行';

CREATE TABLE IF NOT EXISTS user_red_dot (
  id             BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
  user_id        CHAR(8)     NOT NULL COMMENT '8 位用户号',
  red_dot_type   VARCHAR(16) NOT NULL COMMENT 'FOLLOWING关注、FOLLOWER粉丝、FRIEND好友',
  latest_version BIGINT      NOT NULL DEFAULT 0 COMMENT '最新版本，只增不减',
  read_version   BIGINT      NOT NULL DEFAULT 0 COMMENT '已读版本，不能超过 latest_version',
  modified       DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_type (user_id, red_dot_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '用户红点。未读数 = latest_version - read_version';

CREATE TABLE IF NOT EXISTS biz_outbox (
  id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  user_id       CHAR(8)      NOT NULL COMMENT '接收人，8 位用户号',
  message_type  VARCHAR(32)  NOT NULL COMMENT '出站帧 type，例如 red_dot_changed',
  payload       JSON         NOT NULL COMMENT '发给客户端的帧 JSON',
  status        VARCHAR(16)  NOT NULL COMMENT 'PENDING待发布、PROCESSING已领取、SENT已发布、FAILED待处理、ACKED已确认',
  created       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '写入时间，UTC+3',
  claim_token CHAR(36) NULL COMMENT '本次领取编号',
  locked_until DATETIME NULL COMMENT '领取截止时间，UTC+3',
  retry_count INT NOT NULL DEFAULT 0 COMMENT '发布失败次数',
  next_retry_time DATETIME NULL COMMENT '下次可领取时间，UTC+3',
  last_error VARCHAR(255) NULL COMMENT '最近失败类型',
  KEY idx_outbox_retry (status,next_retry_time,id),
  KEY idx_outbox_lease (status,locked_until,id),
  published_at  DATETIME     NULL COMMENT '发布成功时间，UTC+3。未发布为空',
  PRIMARY KEY (id),
  KEY idx_status_id (status, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '业务出站帧。同事务写入，提交后发 Redis，失败留 PENDING';
