-- 首次安装反馈时在业务库 voice 执行。
CREATE TABLE IF NOT EXISTS user_feedback (
  id              BIGINT      NOT NULL AUTO_INCREMENT COMMENT '反馈主键',
  user_id         CHAR(8)     NULL COMMENT '提交人用户号，未登录提交时为空',
  issue_type      VARCHAR(32) NOT NULL COMMENT '问题类型，见 FeedbackIssueType',
  description     TEXT        NOT NULL COMMENT '问题描述，最多200个可见字符',
  whatsapp        TEXT        NULL COMMENT '选填的 WhatsApp 号码，纯数字，保留前导零',
  attachments     JSON        NULL COMMENT '反馈附件对象键数组，按提交顺序排列，图片视频合计最多3个',
  app_version     VARCHAR(32)  NULL COMMENT '反馈提交时的App版本号',
  platform        VARCHAR(16)  NULL COMMENT '反馈提交时的客户端平台，IOS或ANDROID',
  device_model    VARCHAR(128) NULL COMMENT '反馈提交时的手机机型',
  os_version      VARCHAR(32)  NULL COMMENT '反馈提交时的操作系统版本',
  client_language VARCHAR(32)  NULL COMMENT '反馈提交时的客户端语言标签',
  created         DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，UTC+3',
  modified        DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  KEY idx_feedback_user (user_id, id),
  KEY idx_feedback_type (issue_type, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '用户问题反馈，提交后运营可见';
