-- 个人黑名单版 voice 业务库，MySQL 8。暂停关系写入、注销和统计校准后，在同一专用连接整份执行。
-- 无需设置批次或参数。只补缺失的好友行，不删除或覆盖现有记录。执行器遇错即停，未提交时执行 ROLLBACK。
SET time_zone = '+03:00';

-- 已建表时跳过。只创建本次新增的好友表，DDL 独立于数据事务。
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

BEGIN;

-- 存在自关注、账号异常或黑名单与冻结状态不一致时，整次跳过回填，避免按错误来源生成好友。
SET @friend_source_errors = NULL;
SET @friend_source_errors = (
    SELECT COUNT(*)
    FROM user_follow f
    LEFT JOIN user_account a ON a.user_id = f.follower_id
    LEFT JOIN user_account b ON b.user_id = f.following_id
    LEFT JOIN user_blacklist x ON x.user_id = f.follower_id AND x.target_user_id = f.following_id
    LEFT JOIN user_blacklist y ON y.user_id = f.following_id AND y.target_user_id = f.follower_id
    WHERE f.follower_id = f.following_id OR a.user_id IS NULL OR b.user_id IS NULL
       OR a.status = 'CANCELLED' OR b.status = 'CANCELLED'
       OR f.relation_status <> CASE WHEN x.id IS NULL AND y.id IS NULL THEN 'ACTIVE' ELSE 'BLOCKED' END
);

-- 每个方向各匹配一次。保留原始好友时间和同秒排序编号，重复执行时已有方向不变。
INSERT INTO user_friend (user_id, friend_user_id, friend_at, sort_follow_id)
SELECT f.follower_id, f.following_id, GREATEST(f.created, r.created), GREATEST(f.id, r.id)
FROM user_follow f
JOIN user_follow r ON r.follower_id = f.following_id AND r.following_id = f.follower_id
LEFT JOIN user_friend p ON p.user_id = f.follower_id AND p.friend_user_id = f.following_id
WHERE @friend_source_errors = 0
  AND f.relation_status = 'ACTIVE' AND r.relation_status = 'ACTIVE'
  AND f.follower_id <> f.following_id AND p.id IS NULL;

COMMIT;

-- friend_rows 为方向记录总数。其余四列必须全部为 0 才可切换，非零时先排查异常。
-- 仅做核对，不改写历史统计或清理多余记录。
SELECT (SELECT COUNT(*) FROM user_friend) AS friend_rows,
       @friend_source_errors AS source_errors,
       (SELECT COUNT(*)
        FROM user_follow f
        JOIN user_follow r ON r.follower_id = f.following_id AND r.following_id = f.follower_id
        LEFT JOIN user_friend p ON p.user_id = f.follower_id AND p.friend_user_id = f.following_id
        WHERE f.relation_status = 'ACTIVE' AND r.relation_status = 'ACTIVE'
          AND (p.id IS NULL OR p.friend_at <> GREATEST(f.created, r.created)
               OR p.sort_follow_id <> GREATEST(f.id, r.id))) AS missing_or_wrong_order,
       (SELECT COUNT(*)
        FROM user_friend p
        LEFT JOIN user_follow f ON f.follower_id = p.user_id AND f.following_id = p.friend_user_id
                               AND f.relation_status = 'ACTIVE'
        LEFT JOIN user_follow r ON r.follower_id = p.friend_user_id AND r.following_id = p.user_id
                               AND r.relation_status = 'ACTIVE'
        LEFT JOIN user_friend q ON q.user_id = p.friend_user_id AND q.friend_user_id = p.user_id
        WHERE f.id IS NULL OR r.id IS NULL OR q.id IS NULL) AS extra_or_asymmetric,
       (SELECT COUNT(*)
        FROM user_account a
        LEFT JOIN user_statistics s ON s.user_id = a.user_id
        LEFT JOIN (SELECT user_id, COUNT(*) AS num FROM user_friend GROUP BY user_id) p
               ON p.user_id = a.user_id
        WHERE COALESCE(s.friend_count, 0) <> COALESCE(p.num, 0)) AS count_mismatches;
