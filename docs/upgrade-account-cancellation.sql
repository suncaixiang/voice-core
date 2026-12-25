-- 注销时按用户号查询其管理的房间。已有相同联合索引的库无需重复执行。
ALTER TABLE room_admin ADD INDEX idx_user_room (user_id, room_no);
