ALTER TABLE media_change_request
  MODIFY COLUMN user_id CHAR(8) NULL COMMENT '提交人用户号，运营代建房间时为空',
  ADD INDEX idx_change_previous_key (previous_key);
