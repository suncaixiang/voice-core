-- 第三方登录绑定。手工在 voice 库执行。启动不跑迁移。
-- user_id 是 8 位用户号。一个账号只有一种第三方登录。

DROP TABLE IF EXISTS user_identity;

CREATE TABLE IF NOT EXISTS user_identity (
  id                BIGINT       NOT NULL AUTO_INCREMENT,
  user_id           CHAR(8)      NOT NULL COMMENT '8 位用户号。一个账号只有一种第三方登录',
  provider          VARCHAR(16)  NOT NULL COMMENT 'FACEBOOK GOOGLE APPLE',
  provider_subject  VARCHAR(191) NOT NULL COMMENT '平台唯一用户号',
  email             VARCHAR(255) NULL COMMENT '平台邮箱。令牌里没有或未授权时为空',
  created           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  modified          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_user (user_id),
  UNIQUE KEY uk_provider_subject (provider, provider_subject)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '第三方绑定；游客无此行。注销时删除，平台号才能再次注册';
