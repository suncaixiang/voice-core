-- MySQL 8，只读。先选择业务库 voice。执行前后各运行一次，分段结果见配套升级清单。
-- 未选对库、无权查看元数据或部分字段已存在时，停止并人工核对。存在同名字段不代表定义完全一致。
SELECT DATABASE() AS selected_database, @@session.time_zone AS session_time_zone;

-- 逐项显示目标列和实际定义。需同时核对下方旧列与索引结果。
WITH expected (target_table, target_column) AS (
    SELECT 'room_info', 'room_no'
    UNION ALL SELECT 'room_info', 'status'
    UNION ALL SELECT 'room_info', 'dissolved_at'
    UNION ALL SELECT 'room_info', 'close_pending'
    UNION ALL SELECT 'room_info', 'close_retry_at'
    UNION ALL SELECT 'room_follow', 'room_no'
    UNION ALL SELECT 'room_admin', 'id'
    UNION ALL SELECT 'room_admin', 'room_no'
    UNION ALL SELECT 'room_admin', 'user_id'
    UNION ALL SELECT 'room_admin', 'created_by'
    UNION ALL SELECT 'room_admin', 'created'
    UNION ALL SELECT 'room_admin', 'modified'
    UNION ALL SELECT 'biz_outbox', 'claim_token'
    UNION ALL SELECT 'biz_outbox', 'locked_until'
    UNION ALL SELECT 'biz_outbox', 'retry_count'
    UNION ALL SELECT 'biz_outbox', 'next_retry_time'
    UNION ALL SELECT 'biz_outbox', 'last_error'
    UNION ALL SELECT 'media_change_request', 'review_id'
    UNION ALL SELECT 'user_setting', 'default_room_cover_key'
    UNION ALL SELECT 'media_review_record', 'machine_token'
    UNION ALL SELECT 'media_review_record', 'machine_due'
    UNION ALL SELECT 'media_review_record', 'machine_attempts'
)
SELECT e.target_table, e.target_column,
       CASE WHEN COALESCE(DATABASE(), '') <> 'voice' THEN '请先选择业务库'
            WHEN t.table_name IS NULL THEN '表缺失或不可见'
            WHEN c.column_name IS NULL THEN '缺列'
            ELSE '列存在，核对定义' END AS check_result,
       c.column_type, c.is_nullable, c.column_default, c.extra, c.column_comment
FROM expected e
LEFT JOIN information_schema.tables t ON t.table_schema = DATABASE() AND t.table_name = e.target_table
LEFT JOIN information_schema.columns c ON c.table_schema = DATABASE()
    AND c.table_name = e.target_table AND c.column_name = e.target_column
ORDER BY e.target_table, e.target_column;

-- 旧列出现时再判断使用哪个迁移步骤。新结构此处应返回零行。
SELECT table_name, column_name, column_type
FROM information_schema.columns
WHERE table_schema = DATABASE() AND DATABASE() = 'voice'
  AND ((table_name = 'room_admin' AND column_name IN ('room_id', 'created_at'))
    OR (table_name = 'room_follow' AND column_name = 'room_id'))
ORDER BY table_name, column_name;

-- 每个索引按列顺序逐行返回。non_unique 为 0 表示唯一，缺索引时不会显示对应行。
SELECT table_name, index_name, non_unique, seq_in_index, column_name
FROM information_schema.statistics
WHERE table_schema = DATABASE() AND DATABASE() = 'voice'
  AND table_name IN ('room_info', 'room_follow', 'room_admin', 'biz_outbox', 'media_review_record', 'media_change_request')
ORDER BY table_name, index_name, seq_in_index;

-- 换头像和背景图时，申请通过 review_id 绑定审核单。单独检查唯一性，避免缺索引时结果集为空而漏判。
-- 同等约束即使名称不同也可复用。复合唯一键不能保证一张审核单只对应一条申请。
SELECT CASE WHEN COALESCE(DATABASE(), '') <> 'voice' THEN '请先选择业务库'
            WHEN COUNT(*) = 0 THEN '缺少单列唯一索引或不可见'
            ELSE '已具备单列唯一索引' END AS review_id_check,
       GROUP_CONCAT(index_name ORDER BY index_name) AS matching_indexes
FROM (
    SELECT index_name
    FROM information_schema.statistics
    WHERE table_schema = DATABASE() AND table_name = 'media_change_request' AND non_unique = 0
    GROUP BY index_name
    HAVING COUNT(*) = 1 AND MAX(column_name) = 'review_id'
) AS review_indexes;
