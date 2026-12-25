-- 业务库 voice。已有房间表的环境只需新增解散申请表。
CREATE TABLE IF NOT EXISTS room_dissolve_request (
  id                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  room_no           CHAR(7)      NOT NULL COMMENT '申请解散的7位房间号',
  applicant_user_id CHAR(8)      NOT NULL COMMENT '申请人用户号',
  review_status     VARCHAR(20)  NOT NULL DEFAULT 'PENDING' COMMENT '审核状态，见 RoomDissolveReviewStatus',
  expire_time       DATETIME     NOT NULL COMMENT '申请到期时间，UTC+3',
  reviewer_id       BIGINT       NULL COMMENT '运营处理人员主键，系统处理时为空',
  review_remark     VARCHAR(500) NULL COMMENT '审核及解散处理备注',
  reviewed_at       DATETIME     NULL COMMENT '申请处理完成时间，UTC+3',
  created           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '申请时间，UTC+3',
  modified          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
  PRIMARY KEY (id),
  KEY idx_room_request (room_no, id),
  KEY idx_review_expire (review_status, expire_time, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT '房间解散申请';
