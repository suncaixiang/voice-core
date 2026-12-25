-- 存量业务库执行一次，保留 uk_provider_subject，禁止平台身份跨用户复用。
ALTER TABLE user_identity
    DROP INDEX uk_user,
    ADD UNIQUE KEY uk_user_provider (user_id, provider),
    MODIFY COLUMN user_id CHAR(8) NOT NULL COMMENT '8 位用户号，每个平台最多绑定一个账号',
    MODIFY COLUMN provider_subject VARCHAR(191) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin
        NOT NULL COMMENT '第三方平台唯一用户号',
    COMMENT = '第三方账号绑定，主动解绑或注销释放身份';
