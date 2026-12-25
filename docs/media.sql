-- 用户媒体资源和图片审核。手工在 voice 库执行。启动时不建表。

ALTER TABLE user_account
  ADD COLUMN avatar_key VARCHAR(128) NULL COMMENT '已公开的头像对象键。审核中的新图不写这里' AFTER nickname,
  ADD COLUMN background_key VARCHAR(128) NULL COMMENT '已公开的背景图对象键。审核中的新图不写这里' AFTER avatar_key,
  ADD COLUMN introduction VARCHAR(1024) NULL COMMENT '简介，最多200个字素' AFTER background_key;

CREATE TABLE IF NOT EXISTS media_resource (
  id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  scene          VARCHAR(32)  NOT NULL COMMENT 'AVATAR、BACKGROUND、MOMENT、ROOM_COVER、ADMIN、FEEDBACK、LOGIN_FEEDBACK、REPORT',
  object_key     VARCHAR(128) NOT NULL COMMENT '对象键',
  content_type   VARCHAR(64)  NOT NULL COMMENT '按文件内容识别出的类型',
  byte_size      INT          NOT NULL COMMENT '字节数',
  status         VARCHAR(16)  NOT NULL COMMENT 'UPLOADED已上传、REVIEWING审核中、PASSED通过或免审、REJECTED拒绝',
  created        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '上传时间，UTC+3',
  PRIMARY KEY (id),
  UNIQUE KEY uk_object_key (object_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '媒体资源，含反馈附件';

DROP TABLE IF EXISTS media_change_request;

CREATE TABLE IF NOT EXISTS media_change_request (
  id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  user_id       CHAR(8)      NULL COMMENT '提交人用户号，运营代建房间时为空',
  scene         VARCHAR(32)  NOT NULL COMMENT 'AVATAR、BACKGROUND、ROOM_COVER',
  resource_id   BIGINT       NOT NULL COMMENT 'media_resource.id',
  review_id     BIGINT       NULL COMMENT '本次换图绑定的审核单，旧的已结束申请可为空',
  object_key    VARCHAR(128) NOT NULL COMMENT '新对象键',
  previous_key  VARCHAR(128) NULL COMMENT '提交时已公开的对象键',
  status        VARCHAR(16)  NOT NULL COMMENT 'REVIEWING人工待审、PASSED人工通过、REJECTED人工拒绝、CANCELLED取消',
  created       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '提交时间，UTC+3',
  modified      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  UNIQUE KEY uk_change_review (review_id),
  KEY idx_user_scene_status (user_id, scene, status),
  KEY idx_change_previous_key (previous_key),
  KEY idx_resource (resource_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '头像、个人背景和房间封面变更';

CREATE TABLE IF NOT EXISTS media_review_record (
  id                 BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  resource_id        BIGINT       NOT NULL COMMENT 'media_resource.id',
  scene              VARCHAR(32)  NOT NULL COMMENT '资源场景',
  object_key         VARCHAR(128) NOT NULL COMMENT '资源对象键',
  machine_status     VARCHAR(16)  NOT NULL COMMENT '机器初审：PENDING、PASS、REJECT、UNAVAILABLE',
  machine_token CHAR(36) NULL COMMENT '本次机审领取编号',
  machine_due DATETIME NULL COMMENT '机审下次可领取时间，UTC+3',
  machine_attempts INT NOT NULL DEFAULT 0 COMMENT '机审失败次数',
  machine_risk_level VARCHAR(32)  NULL COMMENT '机器风险等级',
  machine_labels     VARCHAR(255) NULL COMMENT '机器命中标签',
  machine_message    VARCHAR(128) NULL COMMENT '机器审核说明',
  machine_at         DATETIME     NULL COMMENT '机器审核时间，UTC+3',
  human_status       VARCHAR(16)  NOT NULL COMMENT '人工复审：PENDING、PASS、REJECT',
  human_reviewer_id  BIGINT       NULL COMMENT '人工复审人，运营后台账号主键',
  human_message      VARCHAR(128) NULL COMMENT '人工审核说明',
  human_at           DATETIME     NULL COMMENT '人工审核时间，UTC+3',
  created            DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，UTC+3',
  modified           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  KEY idx_resource (resource_id),
  KEY idx_machine_due (machine_status, machine_due, id),
  KEY idx_machine_human (machine_status, human_status, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '资源审核记录。机器初审后等待人工复审';
