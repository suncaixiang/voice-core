-- 新库初始化关注、好友、统计、红点和最小 Outbox。存量库请按 user-friend.md 单独升级。
-- 业务时区 GMT+3，与现有 SQL 注释里的 UTC+3 相同。
-- 关联列一律存 8 位用户号 user_account.user_id，不用账号主键。

DROP TABLE IF EXISTS biz_outbox;
DROP TABLE IF EXISTS user_red_dot;
DROP TABLE IF EXISTS user_statistics;
DROP TABLE IF EXISTS user_follow_record;
DROP TABLE IF EXISTS user_friend;
DROP TABLE IF EXISTS user_follow;

CREATE TABLE IF NOT EXISTS user_follow (
  id            BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
  follower_id   CHAR(8)     NOT NULL COMMENT '关注人，8 位用户号',
  following_id  CHAR(8)     NOT NULL COMMENT '被关注人，8 位用户号',
  relation_status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT '关注状态 ACTIVE有效 BLOCKED因个人拉黑冻结',
  created       DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '关注时间，UTC+3',
  PRIMARY KEY (id),
  UNIQUE KEY uk_follower_following (follower_id, following_id),
  KEY idx_follower_status_time (follower_id, relation_status, created, id),
  KEY idx_following_status_time (following_id, relation_status, created, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '用户关注。取消关注物理删除。互相关注即好友';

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

CREATE TABLE IF NOT EXISTS user_blacklist (
    id             BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键',
    user_id        CHAR(8)  NOT NULL COMMENT '拉黑发起人用户号',
    target_user_id CHAR(8)  NOT NULL COMMENT '被拉黑用户号',
    created        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，UTC+3',
    modified       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
                            ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_target (user_id, target_user_id),
    KEY idx_target_user (target_user_id, user_id),
    KEY idx_user_id_page (user_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='个人黑名单';

CREATE TABLE IF NOT EXISTS user_im_blacklist_task (
    id              BIGINT   NOT NULL AUTO_INCREMENT COMMENT '同步任务主键',
    lower_user_id   CHAR(8)  NOT NULL COMMENT '排序较小的用户号',
    higher_user_id  CHAR(8)  NOT NULL COMMENT '排序较大的用户号',
    retry_at        DATETIME NOT NULL COMMENT '下次尝试时间，UTC+3',
    created         DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，UTC+3',
    modified        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
                             ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_pair (lower_user_id, higher_user_id),
    KEY idx_higher_user (higher_user_id),
    KEY idx_retry_id (retry_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='声网私信双向限制同步待办';
