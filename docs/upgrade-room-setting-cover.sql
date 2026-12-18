-- 仅已有 user_setting.default_room_cover_key 的业务库在 room-setting.sql 后执行。
-- 切换期间暂停修改默认封面。仅补齐空值，重复执行不会覆盖运营已保存的新封面。
UPDATE room_setting
SET default_room_cover_key = (
  SELECT NULLIF(TRIM(default_room_cover_key), '') FROM user_setting WHERE id = 1
)
WHERE id = 1 AND default_room_cover_key IS NULL;
-- 旧列暂留用于回滚。新版本只读写 room_setting，不修改历史房间或管理员关系。
