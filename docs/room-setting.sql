-- 在业务库 voice 执行。先建表并初始化，已有房间设置时保留运营修改的值。
CREATE TABLE IF NOT EXISTS room_setting (
  id                     TINYINT      NOT NULL COMMENT '固定为 1 的全局房间设置',
  default_room_cover_key VARCHAR(128) NULL COMMENT '待审或拒绝时展示的运营封面对象键',
  admin_limit            INT          NOT NULL DEFAULT 10 COMMENT '每房管理员上限，由运营配置，不含房主',
  default_seat_mode      VARCHAR(16)  NOT NULL DEFAULT 'FREE' COMMENT '默认上麦方式，FREE 自由上麦、QUEUE 排麦',
  default_queue_mode     VARCHAR(16)  NOT NULL DEFAULT 'AUTO' COMMENT '默认排麦模式，AUTO 自动、MANUAL 手动',
  default_seat_count     TINYINT      NOT NULL DEFAULT 12 COMMENT '默认麦位数，2、6、12 或 24',
  created                DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，UTC+3',
  modified               DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  CONSTRAINT chk_room_setting_singleton CHECK (id = 1),
  CONSTRAINT chk_room_setting_admin_positive CHECK (admin_limit >= 1),
  CONSTRAINT chk_room_setting_seat_count CHECK (default_seat_count IN (2,6,12,24)),
  CONSTRAINT chk_room_setting_seat_mode CHECK (default_seat_mode IN ('FREE','QUEUE')),
  CONSTRAINT chk_room_setting_queue_mode CHECK (default_queue_mode IN ('AUTO','MANUAL'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '房间全局设置';

INSERT INTO room_setting (id)
SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM room_setting WHERE id = 1);
