-- 业务库 voice。仅新增举报表及按接收人读取未确认回执的索引。
CREATE TABLE IF NOT EXISTS user_report (
  id               BIGINT       NOT NULL AUTO_INCREMENT COMMENT '举报记录主键',
  reporter_user_id CHAR(8)      NOT NULL COMMENT '举报人用户号',
  target_user_id   CHAR(8)      NULL COMMENT '被举报用户号，举报房间时为空',
  source           VARCHAR(32)  NOT NULL COMMENT '举报来源，见 ReportSource',
  target_id        VARCHAR(128) NULL COMMENT '举报对象业务编号，消息举报时为空',
  reason_type      VARCHAR(32)  NOT NULL COMMENT '举报原因，见 ReportReasonType',
  details          TEXT         NULL COMMENT '补充说明，最多500个可见字符',
  attachments      JSON         NULL COMMENT '按提交顺序保存的截图与录屏对象键',
  content_snapshot JSON         NOT NULL COMMENT '举报对象提交时的内容快照',
  status           VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT '处理状态，见 ReportStatus',
  handler_id       BIGINT       NULL COMMENT '后台处理人员主键',
  handled_at       DATETIME     NULL COMMENT '处理时间，UTC+3',
  handle_remark    TEXT         NULL COMMENT '内部处理备注',
  created          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，UTC+3',
  modified         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  KEY idx_report_created (created, id),
  KEY idx_report_reporter (reporter_user_id, created, id),
  KEY idx_report_reason (reason_type, created, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT '用户举报记录';

-- 在已创建 biz_outbox 的环境执行一次。
ALTER TABLE biz_outbox ADD INDEX idx_outbox_recipient (user_id, message_type, status, id);
