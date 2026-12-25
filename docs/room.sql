-- 语音房资料和图库。手工在 voice 库执行。启动不跑迁移。
-- 业务时区 GMT+3，与现有 SQL 注释里的 UTC+3 相同。
-- 房主存 8 位用户号。图片只存对象键。背景从图库抄对象键，不存图库 id。

CREATE TABLE IF NOT EXISTS room_background (
  id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  name        VARCHAR(64)  NOT NULL COMMENT '后台辨认用，客户端可展示',
  object_key  VARCHAR(128) NOT NULL COMMENT '运营图对象键，ImageScene.ADMIN',
  enabled     TINYINT      NOT NULL DEFAULT 1 COMMENT '1启用 0停用。不提供删除',
  sort        INT          NOT NULL DEFAULT 0 COMMENT '排序，小的在前。相同再按主键',
  created     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，UTC+3',
  modified    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  KEY idx_enabled_sort (enabled, sort)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '房间背景图库';

CREATE TABLE IF NOT EXISTS room_info (
  id              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '内部主键，仅用于存储和分页',
  room_no         CHAR(7)      NOT NULL COMMENT '对外 7 位房间号，不回收',
  owner_user_id   CHAR(8)      NOT NULL COMMENT '房主，8 位用户号',
  room_name       TEXT         NOT NULL COMMENT '房间名称，4至30个可见字符，支持组合表情',
  cover_key       VARCHAR(128) NULL COMMENT '最新提交的房间封面对象键',
  introduction    TEXT         NULL COMMENT '房间简介，最多200个可见字符',
  announcement    TEXT         NULL COMMENT '房间公告，最多300个可见字符',
  background_key  VARCHAR(128) NULL COMMENT '背景图对象键。从图库抄来，空则客户端用默认图',
  country_code    CHAR(2)      NOT NULL COMMENT '国家 ISO alpha2。创建时抄房主，资料更新时同步',
  password_hash   VARCHAR(72)  NULL COMMENT '房间密码摘要，公开房为空',
  access_type     VARCHAR(16)  NOT NULL COMMENT 'OPEN公开、PASSWORD密码房',
  seat_count      TINYINT      NOT NULL DEFAULT 12 COMMENT '麦位数，仅 2/6/12/24',
  seat_mode       VARCHAR(16)  NOT NULL DEFAULT 'FREE' COMMENT 'FREE自由上麦、QUEUE排麦',
  queue_mode      VARCHAR(16)  NOT NULL DEFAULT 'AUTO' COMMENT 'MANUAL手动排麦、AUTO自动排麦',
  status          VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE正常、DISSOLVED已解散',
  close_pending TINYINT NOT NULL DEFAULT 0 COMMENT '解散后待清理在线状态，1待处理 0已完成',
  close_retry_at DATETIME NULL COMMENT '下次可领取清理任务的时间，UTC+3',
  KEY idx_room_close (close_pending,close_retry_at),
  dissolved_at    DATETIME     NULL COMMENT '解散时间，UTC+3。未解散为空',
  created         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，UTC+3',
  modified        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  UNIQUE KEY uk_room_no (room_no),
  KEY idx_owner_user_id (owner_user_id),
  KEY idx_room_cover_key (cover_key),
  KEY idx_status_id (status, id),
  KEY idx_room_country_status_id (country_code, status, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '语音房资料';

-- 已经按旧脚本建过一人一间唯一索引时执行：
-- ALTER TABLE room_info DROP INDEX uk_owner_user_id, ADD KEY idx_owner_user_id (owner_user_id);

-- 已经建过不含状态列的 room_info 时执行：
-- ALTER TABLE room_info
--   ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE正常、DISSOLVED已解散' AFTER queue_mode,
--   ADD COLUMN dissolved_at DATETIME NULL COMMENT '解散时间，UTC+3。未解散为空' AFTER status,
--   ADD KEY idx_status_id (status, id);

CREATE TABLE IF NOT EXISTS room_follow (
  id        BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键',
  user_id   CHAR(8)  NOT NULL COMMENT '关注人，8 位用户号',
  room_no   CHAR(7)  NOT NULL COMMENT '7 位房间号。不存内部房间 ID',
  created   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '关注时间，UTC+3',
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_room (user_id, room_no),
  KEY idx_user_time (user_id, created, id),
  KEY idx_room_time (room_no, created, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '房间关注。取消关注物理删除，解散不级联删边';

-- 已经按内部房间 ID 建过 room_follow 时执行：
-- ALTER TABLE room_follow
--   ADD COLUMN room_no CHAR(7) NULL COMMENT '7 位房间号。不存内部房间 ID' AFTER user_id;
-- UPDATE room_follow f INNER JOIN room_info r ON r.id = f.room_id SET f.room_no = r.room_no;
-- ALTER TABLE room_follow
--   MODIFY room_no CHAR(7) NOT NULL COMMENT '7 位房间号。不存内部房间 ID',
--   DROP INDEX uk_user_room,
--   DROP INDEX idx_room_time,
--   DROP COLUMN room_id,
--   ADD UNIQUE KEY uk_user_room (user_id, room_no),
--   ADD KEY idx_room_time (room_no, created, id);

-- 不建 room_member。已经建过时执行：
-- DROP TABLE IF EXISTS room_member;

CREATE TABLE IF NOT EXISTS room_admin (
  id         BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键',
  room_no    CHAR(7)  NOT NULL COMMENT '7 位房间号',
  user_id    CHAR(8)  NOT NULL COMMENT '管理员，8 位用户号',
  created_by CHAR(8)  NOT NULL COMMENT '设置管理员的房主，8 位用户号',
  created    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，UTC+3',
  modified   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  UNIQUE KEY uk_room_user (room_no, user_id),
  KEY idx_user_room (user_id, room_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '房间管理员';

CREATE TABLE IF NOT EXISTS room_blacklist (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  room_no CHAR(7) NOT NULL COMMENT '房间号',
  user_id CHAR(8) NOT NULL COMMENT '被拉黑用户号',
  operator_user_id CHAR(8) NOT NULL COMMENT '操作用户号',
  created DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  modified DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (id),
  UNIQUE KEY uk_room_user (room_no,user_id),
  KEY idx_room_id (room_no,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='房间黑名单';

CREATE TABLE IF NOT EXISTS room_dissolve_request (
  id                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  room_no           CHAR(7)      NOT NULL COMMENT '申请解散的7位房间号',
  applicant_user_id CHAR(8)      NOT NULL COMMENT '申请人用户号',
  review_status     VARCHAR(20)  NOT NULL DEFAULT 'PENDING' COMMENT '审核状态，见 RoomDissolveReviewStatus',
  expire_time       DATETIME     NOT NULL COMMENT '申请到期时间，UTC+3',
  reviewer_id       BIGINT       NULL COMMENT '运营处理人员主键，系统处理时为空',
  review_remark     VARCHAR(500) NULL COMMENT '审核及解散处理备注',
  reviewed_at       DATETIME     NULL COMMENT '申请处理完成时间，UTC+3',
  created           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '申请时间，UTC+3',
  modified          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  KEY idx_room_request (room_no, id),
  KEY idx_review_expire (review_status, expire_time, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '房间解散申请';

CREATE TABLE IF NOT EXISTS room_operation_log (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
  room_no CHAR(7) NOT NULL COMMENT '房间号',
  operator_type VARCHAR(16) NOT NULL COMMENT '操作来源',
  operator_user_id CHAR(8) NULL COMMENT '操作用户号',
  operator_admin_id BIGINT NULL COMMENT '后台账号主键',
  operator_role VARCHAR(16) NULL COMMENT '操作时的角色',
  operation_type VARCHAR(32) NOT NULL COMMENT '操作类型',
  before_data JSON NULL COMMENT '修改前数据',
  after_data JSON NULL COMMENT '修改后数据',
  created DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  modified DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (id),
  KEY idx_room_id (room_no,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='房间操作记录';

CREATE TABLE IF NOT EXISTS room_event_task (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '任务主键',
  room_no CHAR(7) NOT NULL COMMENT '房间号',
  event_type VARCHAR(32) NOT NULL COMMENT 'ROOM_INFO_CHANGED 资料，ROOM_ADMIN_ADDED/ROOM_ADMIN_REMOVED 角色，ROOM_BLACKLISTED 原会话清理',
  changed_fields VARCHAR(255) NULL COMMENT '需重新读取的公开字段名，逗号分隔',
  user_id CHAR(8) NULL COMMENT '角色变更或原会话清理的目标用户号',
  session_digest CHAR(64) NULL COMMENT '原房间会话的 SHA-256 摘要',
  former_admin TINYINT NOT NULL DEFAULT 0 COMMENT '旧版清理任务是否同时通知撤销管理员',
  retry_at DATETIME NOT NULL COMMENT '最早补偿时间，UTC+3',
  created DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，UTC+3',
  modified DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  KEY idx_retry (retry_at,id),
  KEY idx_room_user (room_no,user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='房间事件任务，处理成功后删除';
