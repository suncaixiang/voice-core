-- 在 voice 业务库执行。每次第三方登录或游客转正成功追加一条，游客登录不记录。
CREATE TABLE IF NOT EXISTS user_login_record (
  id              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  user_id         CHAR(8)      NOT NULL COMMENT '本次登录或转正的用户号',
  device_id       VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL COMMENT '本次授权设备号，区分大小写',
  login_method    VARCHAR(16)  NOT NULL COMMENT '本次授权平台，GOOGLE、FACEBOOK、APPLE',
  platform        VARCHAR(16)  NOT NULL COMMENT '客户端平台，IOS 或 ANDROID',
  app_version     VARCHAR(32)  NOT NULL COMMENT 'App 版本号',
  device_model    VARCHAR(128) NULL COMMENT '手机机型',
  os_version      VARCHAR(32)  NULL COMMENT '操作系统版本',
  client_language VARCHAR(32)  NOT NULL COMMENT '客户端语言标签',
  login_ip        VARCHAR(45)  NOT NULL COMMENT '登录 IP 地址',
  created         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '登录或转正时间，UTC+3',
  modified        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  KEY idx_login_device (device_id),
  KEY idx_login_user (user_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='正式账号第三方登录记录';
