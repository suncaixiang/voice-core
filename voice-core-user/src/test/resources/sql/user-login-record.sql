-- H2 事务测试共用同一份登录记录结构，同一设备允许多次授权。
CREATE TABLE user_login_record (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id CHAR(8) NOT NULL,
  device_id VARCHAR(128) NOT NULL,
  login_method VARCHAR(16) NOT NULL,
  platform VARCHAR(16) NOT NULL,
  app_version VARCHAR(32) NOT NULL,
  device_model VARCHAR(128),
  os_version VARCHAR(32),
  client_language VARCHAR(32) NOT NULL,
  login_ip VARCHAR(45) NOT NULL,
  created TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  modified TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
