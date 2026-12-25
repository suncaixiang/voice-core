-- 声网 Agora Chat 账号。手工在 voice 库执行。启动时不建表。
-- 业务时区 GMT+3，与现有 SQL 注释里的 UTC+3 相同。
-- 聊天记录、会话和未读不落本库，由声网套餐保存。
-- user_id 是 8 位用户号。im_user_id 为 u + 该号，例如 u59765974。
--
-- 配置（voice.agora.chat）：
--   app-id               声网 App ID
--   app-certificate      声网证书，用环境变量，不要写进仓库
--   rest-host            REST 域名，不含协议
--   user-token-ttl       默认 24h，最长 24h
--   app-token-ttl        REST 用 App Token 有效期，默认 24h
-- 三项都配齐才调声网。local/test 写在 profile YAML；PROD 用 AGORA_CHAT_APP_ID、AGORA_CHAT_APP_CERTIFICATE、AGORA_CHAT_REST_HOST。

DROP TABLE IF EXISTS user_im_account;

CREATE TABLE IF NOT EXISTS user_im_account (
  id               BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  user_id          CHAR(8)      NOT NULL COMMENT '8 位用户号',
  im_user_id       VARCHAR(64)  NOT NULL COMMENT '声网 username，u + 8 位用户号，例如 u59765974',
  provider_uuid    VARCHAR(64)  NULL COMMENT '声网返回的 uuid。签发 User Token 用 username',
  register_status  VARCHAR(16)  NOT NULL COMMENT 'PENDING待注册、REGISTERED已注册、FAILED失败、SKIPPED_GUEST游客跳过、DELETE_PENDING待删除',
  registered_at    DATETIME     NULL COMMENT '远端注册成功时间，UTC+3',
  created          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，UTC+3',
  modified         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  UNIQUE KEY uk_user (user_id),
  UNIQUE KEY uk_im_user (im_user_id),
  KEY idx_status_id (register_status, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '声网 IM 账号。聊天记录不落本库';
