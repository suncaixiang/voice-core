-- 已有反馈表的环境在业务库 voice 执行，历史反馈保留空值。
ALTER TABLE user_feedback ADD COLUMN (
  app_version     VARCHAR(32)  NULL COMMENT '反馈提交时的App版本号',
  platform        VARCHAR(16)  NULL COMMENT '反馈提交时的客户端平台，IOS或ANDROID',
  device_model    VARCHAR(128) NULL COMMENT '反馈提交时的手机机型',
  os_version      VARCHAR(32)  NULL COMMENT '反馈提交时的操作系统版本',
  client_language VARCHAR(32)  NULL COMMENT '反馈提交时的客户端语言标签'
);
