-- 供 voice 存量库按需执行一次。新库的 room.sql 已包含该索引。
-- 先核对 room_info 已有索引，若已存在等效索引则跳过。保留全量列表使用的 idx_status_id。
ALTER TABLE room_info
  ADD KEY idx_room_country_status_id (country_code, status, id);
