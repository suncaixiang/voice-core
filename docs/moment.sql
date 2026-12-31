-- 用户动态、图片、点赞和评论。手工在 voice 库执行。启动时不建表。
-- 动态图审核走 media_review_record，不写入 media_change_request。
-- 作者、点赞人、评论人一律存 8 位用户号。

DROP TABLE IF EXISTS user_moment_comment;
DROP TABLE IF EXISTS user_moment_like;
DROP TABLE IF EXISTS user_moment_image;
DROP TABLE IF EXISTS user_moment;

CREATE TABLE IF NOT EXISTS user_moment (
  id               BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
  user_id          CHAR(8)       NOT NULL COMMENT '作者，8 位用户号',
  content          VARCHAR(8000) NULL COMMENT '正文，屏蔽词替换后保存，可空',
  image_count      TINYINT       NOT NULL DEFAULT 0 COMMENT '图片张数，0到9',
  like_count       INT           NOT NULL DEFAULT 0 COMMENT '点赞数，非负',
  comment_count    INT           NOT NULL DEFAULT 0 COMMENT '未删除的一级评论及所有回复的总数，非负',
  status           VARCHAR(16)   NOT NULL COMMENT 'PENDING上传中、COMPLETED发布成功、FAILED上传失败、DELETED已删除',
  deleted_at       DATETIME      NULL COMMENT '删除时间，UTC+3。未删为空',
  deleted_by_type  VARCHAR(16)   NULL COMMENT 'ACCOUNT作者自删、ADMIN运营删。未删为空',
  deleted_by_id    VARCHAR(32)   NULL COMMENT 'ACCOUNT时为 8 位用户号，ADMIN时为 sys_user.id。未删为空',
  created          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '发布时间，UTC+3',
  modified         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  KEY idx_user_id (user_id, id),
  KEY idx_status_id (status, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '用户动态';

CREATE TABLE IF NOT EXISTS user_moment_image (
  id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  moment_id   BIGINT       NOT NULL COMMENT 'user_moment.id',
  resource_id BIGINT       NOT NULL COMMENT 'media_resource.id',
  object_key  VARCHAR(128) NOT NULL COMMENT '对象键',
  sort        TINYINT      NOT NULL COMMENT '顺序，0到8',
  status      VARCHAR(16)  NOT NULL COMMENT 'PENDING待审、PASSED通过、REJECTED拒绝',
  created     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '绑定时间，UTC+3',
  modified    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  UNIQUE KEY uk_moment_sort (moment_id, sort),
  UNIQUE KEY uk_resource (resource_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '动态图片。绑定后不再更换';

CREATE TABLE IF NOT EXISTS user_moment_like (
  id         BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键',
  moment_id  BIGINT   NOT NULL COMMENT 'user_moment.id',
  user_id    CHAR(8)  NOT NULL COMMENT '点赞人，8 位用户号',
  created    DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '点赞时间，UTC+3',
  PRIMARY KEY (id),
  UNIQUE KEY uk_moment_user (moment_id, user_id),
  KEY idx_moment_id (moment_id, id),
  KEY idx_user_id (user_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '动态点赞。同一用户对一条动态最多一赞';

CREATE TABLE IF NOT EXISTS user_moment_comment (
  id                BIGINT        NOT NULL AUTO_INCREMENT COMMENT '主键',
  moment_id         BIGINT        NOT NULL COMMENT 'user_moment.id',
  user_id           CHAR(8)       NOT NULL COMMENT '评论人，8 位用户号',
  content           VARCHAR(2000) NOT NULL COMMENT '正文，屏蔽词替换后保存',
  parent_id         BIGINT        NULL COMMENT '所属一级评论 id。一级评论为空。回复一律挂在一级评论上，不再嵌套',
  reply_to_user_id  CHAR(8)       NULL COMMENT '被回复用户 8 位号。一级评论为空。回复某条回复时仍是那条回复的作者',
  status            VARCHAR(16)   NOT NULL COMMENT 'NORMAL正常、DELETED已删除',
  deleted_at        DATETIME      NULL COMMENT '删除时间，UTC+3。未删为空',
  delete_role       VARCHAR(16)   NULL COMMENT 'SELF本人、MOMENT_OWNER动态作者、ADMIN运营。未删为空',
  deleted_by_id     VARCHAR(32)   NULL COMMENT 'SELF和MOMENT_OWNER时为 8 位用户号，ADMIN时为 sys_user.id。未删为空',
  created           DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '评论时间，UTC+3',
  modified          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  KEY idx_moment_id (moment_id, id),
  KEY idx_moment_parent (moment_id, parent_id, id),
  KEY idx_user_id (user_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '动态评论和回复';
