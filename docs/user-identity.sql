-- 第三方登录绑定。手工在 voice 库执行。启动不跑迁移。
-- user_id 是 8 位用户号。一个正式账号在每个平台各保留一条绑定。

DROP TABLE IF EXISTS user_identity;

CREATE TABLE IF NOT EXISTS user_identity (
  id                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  user_id           CHAR(8)      NOT NULL COMMENT '8 位用户号，每个平台最多绑定一个账号',
  provider          VARCHAR(16)  NOT NULL COMMENT 'FACEBOOK GOOGLE APPLE',
  provider_subject  VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL COMMENT '第三方平台唯一用户号',
  email             VARCHAR(255) NULL COMMENT '平台邮箱。令牌里没有或未授权时为空',
  created           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，UTC+3',
  modified          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_provider (user_id, provider),
  UNIQUE KEY uk_provider_subject (provider, provider_subject)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '第三方账号绑定，主动解绑或注销释放身份';
