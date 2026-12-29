-- 已有反馈表的环境在业务库 voice 执行，只更新问题描述长度说明。
ALTER TABLE user_feedback
  MODIFY COLUMN description TEXT NOT NULL COMMENT '问题描述，最多500个可见字符';
