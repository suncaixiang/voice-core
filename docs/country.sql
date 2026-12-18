-- 国家/地区。手工在 voice 库执行。启动时不建表。
CREATE TABLE IF NOT EXISTS country (
  id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  name          VARCHAR(64)  NOT NULL COMMENT '国家/地区名称',
  alpha2        CHAR(2)      NOT NULL COMMENT '二位代码',
  alpha3        CHAR(3)      NOT NULL COMMENT '三位代码',
  numeric_code  CHAR(3)      NOT NULL COMMENT '数字代码，保留前导零',
  dial_code     VARCHAR(4)   NOT NULL COMMENT '电话区号，不含加号',
  flag_key      VARCHAR(128) NOT NULL COMMENT '旗帜对象键',
  enabled       TINYINT      NOT NULL DEFAULT 1 COMMENT '1启用 0停用',
  sort          INT          NOT NULL DEFAULT 0 COMMENT '排序，小的在前',
  created       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，UTC+3',
  modified      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  UNIQUE KEY uk_alpha2 (alpha2),
  UNIQUE KEY uk_alpha3 (alpha3),
  UNIQUE KEY uk_numeric_code (numeric_code),
  KEY idx_sort (sort)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '国家/地区';
