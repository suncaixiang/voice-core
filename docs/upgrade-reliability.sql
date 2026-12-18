-- 仅供存量库执行一次。新库直接使用 relation.sql 和 room.sql。
ALTER TABLE biz_outbox
  ADD claim_token CHAR(36) NULL COMMENT '本次领取编号',
  ADD locked_until DATETIME NULL COMMENT '领取截止时间，UTC+3',
  ADD retry_count INT NOT NULL DEFAULT 0 COMMENT '发布失败次数',
  ADD next_retry_time DATETIME NULL COMMENT '下次可领取时间，UTC+3',
  ADD last_error VARCHAR(255) NULL COMMENT '最近失败类型',
  ADD KEY idx_outbox_retry (status,next_retry_time,id),
  ADD KEY idx_outbox_lease (status,locked_until,id);

ALTER TABLE room_info
  ADD close_pending TINYINT NOT NULL DEFAULT 0 COMMENT '解散后待清理在线状态，1待处理 0已完成',
  ADD close_retry_at DATETIME NULL COMMENT '下次可领取清理任务的时间，UTC+3',
  ADD KEY idx_room_close (close_pending,close_retry_at);
