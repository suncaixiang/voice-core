-- 存量 voice 库按需执行一次。已有等效索引或按 moment.sql 建表的新库跳过。
-- 按动态和点赞主键倒序翻页，保留原有唯一键约束同一用户只赞一次。
ALTER TABLE user_moment_like
  ADD KEY idx_moment_id (moment_id, id);
