-- 仅适用于已部署旧版统一资源表、用 TEMPORARY 表示未提交反馈附件的业务库。
-- 先停旧版 App 实例，避免旧任务继续清理。仅变更待使用资源，不触碰已绑定或已失效记录。
UPDATE media_resource
SET status = 'PASSED'
WHERE scene = 'FEEDBACK' AND status = 'TEMPORARY';
