# 问题反馈部署与验收

## 业务库 SQL

已有反馈表且还没有客户端环境字段的库，发布前执行 [客户端环境增量 SQL](upgrade-feedback-client.sql)。只新增五个可空列，历史记录不回填。新库直接执行 [feedback.sql](feedback.sql)。后台列表沿用 `language`，对应库中的 `client_language`。

在业务库 `voice` 按当前表结构选择一条路径。连接时区使用 UTC+3。App 启动不会自动迁移，升级前先备份。反馈只使用 `media_resource` 和 `user_feedback` 两张业务表。

| 当前数据库 | 执行顺序 |
|---|---|
| 已有媒体表，尚未启用反馈 | 需要时执行 [upgrade-feedback-resources.sql](upgrade-feedback-resources.sql)，再执行 [feedback.sql](feedback.sql) |
| 旧版反馈仍使用独立的 `user_feedback_attachment` 表 | 停旧版 App，执行 [migrate-feedback-attachments.sql](migrate-feedback-attachments.sql) |
| 旧版使用 `TEMPORARY` 标识未提交的反馈附件 | 停旧版 App，执行 [upgrade-feedback-upload.sql](upgrade-feedback-upload.sql)，仅将待提交反馈资源转为 `PASSED` |
| 已使用统一媒体表保存反馈附件 | 按下文核对媒体表和反馈表的列 |
| 新库，已按新版 [media.sql](media.sql) 建好资源表 | 只需执行 [feedback.sql](feedback.sql) |

如存在 `media_resource.user_id`，备份后停用仍读写上传账号或绑定状态的旧服务，再执行 [upgrade-drop-media-resource-user-id.sql](upgrade-drop-media-resource-user-id.sql)。脚本将反馈场景的旧 `BOUND` 转为 `PASSED`，删除资源表上传账号列。无此列时跳过。

已有 `user_feedback` 表且 `user_id` 不允许为空时，发布前在业务库执行 [upgrade-feedback-anonymous.sql](upgrade-feedback-anonymous.sql)。新库的 [feedback.sql](feedback.sql) 已允许为空。已有反馈保留原提交人。

已有反馈表且 `description` 注释仍为最多 200 个可见字符时，发布前执行 [upgrade-feedback-description.sql](upgrade-feedback-description.sql)。列类型保持 `TEXT`，提交校验改为最多 500 个可见字符。新库直接使用更新后的 [feedback.sql](feedback.sql)。

已有库不要重跑全量 `media.sql`。新版无需资源编号和过期索引。旧版已有的可空列和索引可保留，应用不再读写编号。已提交反馈的附件列表保持不变。

旧双表迁移需要 MySQL 8.0.14 或更高版本及表结构变更、存储过程权限。脚本校验归属、数量和顺序，保留对象键和上传时间，不移动或删除文件。成功后旧表改名为 `user_feedback_attachment_backup`。原有未提交的旧编号无法直接提交，新客户端重新上传并使用 `objectKeys`。

## 上线顺序

1. 先按上表升级业务库，再发布服务。旧实例需要全部停止，避免旧版定时任务继续运行。
2. 已有后台库 `voice_admin` 执行 [upgrade-feedback-menu.sql](../../voice-admin/docs/upgrade-feedback-menu.sql)，依赖现有的 `sys_user.permission_version` 和 `sys_rbac_guard`。新建后台库直接用 [sys-rbac.sql](../../voice-admin/docs/sys-rbac.sql)，已包含用户反馈菜单。两种方式择一。
3. App 和 Admin 使用同一媒体存储及 CloudFront 域名。`feedback/` 与图片目录采用相同的分发规则，无需开放 S3 匿名读取。若之前单独限制了该目录，上线前需核对 CloudFront 是否允许访问。完整链接可直接访问文件，历史附件也受该规则影响。该目录不配置自动删除。
4. 网关为 `POST /app/media/images/upload` 和 `POST /app/media/images/upload-anonymous` 放行单个 50 MiB 文件及 multipart 开销。每个请求只有一个 `file`，多文件可以并行请求。
5. 使用更新后的 Core 构建并发布 App 与 Admin。后台前端注册 `user/feedback/index` 组件和 `/user/feedback` 路由。超级管理员默认可见，其他运营角色在角色管理中按需授予 `user:feedback:list`。刷新账号菜单和权限。

## 数据与验收

- 普通和免登录反馈均保留本次提交的 App 版本、平台、手机机型、系统版本及语言。反馈记录不存设备号。语言标签超过 32 个字符时按完整子标签截取。历史反馈的五个字段都可为空。
- `X-Device-Model` 和 `X-OS-Version` 独立选填。提交反馈时分别写入 `device_model` 和 `os_version`，缺失或空白的字段存 `NULL`。去除首尾空白后机型超过 128 个字符或系统版本超过 32 个字符返回 `40000`。
- App 使用已登录游客经媒体接口上传图片、MP4 和 MOV，`scene=FEEDBACK`，上传返回 `objectKey` 和 `url`。`media_resource` 记录对象键、文件信息及 `PASSED` 状态。上传次数不限，不按时间失效，不定时清理。
- 提交时传 `objectKeys`，最多 3 个。同一条反馈内的键不可重复。按场景批量校验资源存在，按原顺序写入 `user_feedback.attachments`。不更新媒体表，同一资源可在不同反馈中复用。
- 多传一个文件后选择其中任意 3 个提交，核对后台预览顺序、号码前导零和描述。提交 4 个、附件不存在、跨场景或单次重复引用均应整单失败。纯文字反馈的附件为空数组。
- 未登录只可查询和提交 `LOGIN_REGISTRATION`，提交人为空。通过 `POST /app/media/images/upload-anonymous?scene=LOGIN_FEEDBACK` 上传到 `feedback/login/`，用 `POST /app/feedback/submit-anonymous` 提交，两次请求均可选传凭证。已登录也能提交登录与注册问题，按当前账号记录提交人。登录前上传的 `LOGIN_FEEDBACK` 附件登录后仍能提交。提交时只检查附件在对应场景中是否存在。已登录游客和普通用户通过 `POST /app/feedback/submit` 提交其他 7 项。类型查询、上传和提交带凭证时仍校验登录状态。后台没有查看权限的账号不能查询反馈列表。
- 对比上传响应和后台列表，同一个 `objectKey` 在同一域名下应生成相同的展示地址。用返回的地址直接打开图片和视频，检查文件可访问且类型正确。
- 联调字段见 [App 问题反馈](../../voice-app/voice-app-web/docs/feedback.md)和[运营后台用户反馈第 6.2 节](../../voice-admin/docs/admin-frontend.md)。
