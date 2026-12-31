-- 个人黑名单增量，仅在业务库执行一次，保留现有关注记录。
CREATE TABLE user_blacklist (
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

ALTER TABLE user_follow
    ADD COLUMN relation_status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'
        COMMENT '关注状态 ACTIVE有效 BLOCKED因个人拉黑冻结',
    DROP INDEX idx_follower_time,
    DROP INDEX idx_following_time,
    ADD INDEX idx_follower_status_time (follower_id, relation_status, created, id),
    ADD INDEX idx_following_status_time (following_id, relation_status, created, id);

CREATE TABLE user_im_blacklist_task (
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
