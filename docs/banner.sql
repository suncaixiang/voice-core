-- Banner。手工在 voice 库执行。启动时不建表。
CREATE TABLE IF NOT EXISTS banner (
  id           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  placement    VARCHAR(16)  NOT NULL COMMENT 'HOME首页、DISCOVER发现页、ROOM房间页。一条只属于一个位置',
  title        VARCHAR(64)  NOT NULL COMMENT '后台列表辨认用，客户端不返回',
  image_key    VARCHAR(128) NOT NULL COMMENT 'Banner图对象键',
  jump_type    VARCHAR(16)  NOT NULL COMMENT 'INTERNAL内部页面、EMBEDDED_H5内嵌H5、EXTERNAL外链',
  page_code    VARCHAR(16)  NULL COMMENT '内部页面：ROOM房间、PROFILE个人主页。两种H5为空',
  jump_target  VARCHAR(512) NOT NULL COMMENT '房间号、8位用户号或https地址',
  enabled      TINYINT      NOT NULL DEFAULT 1 COMMENT '1启用 0停用。不提供删除',
  sort         INT          NOT NULL DEFAULT 0 COMMENT '排序，小的在前。相同排序再按主键从小到大',
  start_at     DATETIME     NULL COMMENT '开始时间，UTC+3。空表示不限制这一端',
  end_at       DATETIME     NULL COMMENT '结束时间，UTC+3。空表示不限制这一端',
  created      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，UTC+3',
  modified     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  KEY idx_placement_enabled_sort (placement, enabled, sort)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT 'Banner';
