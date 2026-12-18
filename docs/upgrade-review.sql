-- 仅存量业务库执行一次，新库使用 media.sql。
ALTER TABLE media_review_record
  ADD machine_token CHAR(36) NULL COMMENT '本次机审领取编号',
  ADD machine_due DATETIME NULL COMMENT '机审下次可领取时间，UTC+3',
  ADD machine_attempts INT NOT NULL DEFAULT 0 COMMENT '机审失败次数',
  ADD KEY idx_machine_due (machine_status, machine_due, id);
