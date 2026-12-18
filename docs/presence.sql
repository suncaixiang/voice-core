-- 用户最近登录、上线和全部下线时间。实时在线只看 Redis，这三列只在边沿写入，心跳不更新。
-- 业务时区 GMT+3。手工在 voice 库执行。启动不跑迁移。

ALTER TABLE user_account
    ADD COLUMN last_login_at DATETIME(3) NULL COMMENT '最近一次登录时间，GMT+3' AFTER cancelled_at,
    ADD COLUMN last_online_at DATETIME(3) NULL COMMENT '最近一次从离线变为在线的时间，GMT+3' AFTER last_login_at,
    ADD COLUMN last_offline_at DATETIME(3) NULL COMMENT '最近一次全部连接失效的时间，GMT+3' AFTER last_online_at;
