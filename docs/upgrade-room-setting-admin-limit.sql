-- 仅旧版 room_setting 含 chk_room_setting_admin_limit 约束时，在业务库执行一次。
-- 保留已配置的名额。改用 INT，避免 TINYINT 限制运营可填写的人数。
ALTER TABLE room_setting
  DROP CHECK chk_room_setting_admin_limit,
  MODIFY COLUMN admin_limit INT NOT NULL DEFAULT 10 COMMENT '每房管理员上限，由运营配置，不含房主',
  ADD CONSTRAINT chk_room_setting_admin_positive CHECK (admin_limit >= 1);
