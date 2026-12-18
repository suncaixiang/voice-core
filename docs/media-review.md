# 图片审核与展示

头像、个人背景图、动态图和房间封面遵循同一规则。机审和人工可以按任意顺序完成。人工只有一次决定机会，决定后优先级最高。

| 人工结果 | 机审结果 | App 展示 | 仍可人工处理 |
| --- | --- | --- | --- |
| 待审 | 待审或服务不可用 | 默认图 | 是 |
| 待审 | 通过 | 原图 | 是 |
| 待审 | 拒绝 | 默认图 | 是 |
| 通过 | 任意 | 原图 | 否 |
| 拒绝 | 任意 | 默认图 | 否 |

## 上传与审核

App 和运营后台共用 `MediaResourceService.upload`。入口校验允许的 `scene` 和登录身份，Core 统一识别文件头、写入对象存储并登记资源。`ImageScene.needsReview()` 决定新上传资源的初始状态。上传时不发起审核，图片和视频统一使用 `MediaStorageService.publicUrl` 生成展示地址。

| 上传场景 | 允许的文件 | 上传后的处理 |
| --- | --- | --- |
| App 头像、背景、动态、房间封面 | 图片 | 登记为 `UPLOADED`，提交对应业务时发起审核 |
| App 登录与注册问题 `LOGIN_FEEDBACK` | 图片（不含 SVG）、MP4、MOV | 仅用于登录与注册问题，登记为 `PASSED`，免审核 |
| App 其他反馈 `FEEDBACK` | 图片（不含 SVG）、MP4、MOV | 登记为 `PASSED`，免审核 |
| 运营后台 `ADMIN` | 图片 | 登记为 `PASSED`，可直接使用 |

## 审核时序

```mermaid
sequenceDiagram
    participant U as App
    participant C as Core
    participant D as 业务库
    participant M as 机审服务
    participant A as 运营后台
    U->>C: 提交换图、发布动态或创建房间
    C->>D: 同一事务绑定上传资源、创建审核单、保存业务数据
    C-->>U: 初始展示默认图
    par 提交后异步机审
        C->>D: 按审核编号领取并记录租约
        C->>M: 请求审核，期间不持有数据库行锁
        M-->>C: 返回机审结果
        C->>D: 锁审核单，校验领取编号并保存机审字段
        alt 人工仍待审且申请有效
            C->>D: 通过展示原图，拒绝展示默认图
        else 人工已决定或申请已取消
            Note over C,D: 只保留机审结果
        end
    and 任意时刻人工审核
        A->>C: 批量提交人工决定
        C->>D: 锁审核单，校验仍待人工处理
        C->>D: 人工结论覆盖机审，更新资源及关联业务
        C-->>A: 同一批次全部成功或全部回滚
    end
    U->>C: 重新读取业务数据
    C-->>U: 返回当前生效的图片地址
```

动态帖级结果变更时，在审核事务内写入 `biz_outbox`，提交后向作者推送 `moment_publish_result`。头像、背景和房间封面仍通过刷新获取结果。上传响应和后台审核预览用于查看待审原图，App 业务页面以最近一次业务接口返回的地址为准。未配置对应默认图时返回空，客户端使用本地占位图。

## 数据与并发

- `media_review_record` 分别保留机器和人工结果。机审领取编号校验与写回、人工决定都在业务库事务内完成。人工按审核编号升序加锁，过期或已处理的审核单使整批回滚。
- `media_resource.status` 反映生效结果。`REVIEWING` 表示尚无结论，`PASSED` 和 `REJECTED` 均可由人工纠正。资源必须从 `UPLOADED` 原子领取，避免同一上传并发绑定多张审核单。
- 头像和背景图按 `media_change_request.review_id` 绑定审核单。机审生效时申请仍为 `REVIEWING`，人工定案才改为 `PASSED` 或 `REJECTED`。换图、清图和审核写回都锁定账号，取消的旧单即使关联同一资源也不能覆盖新图。本人和其他用户统一读取账号公开键。提交时和拒绝时按当时设置写入默认图，头像按性别选择。
- 动态仅 `PASSED` 的单图展示原图。审核中为 `PENDING`，仅作者可见。全部图片审完时，无正文且全图拒绝的帖子为 `FAILED`，在 App 隐藏，其余为 `COMPLETED`，拒绝的图片按原位置显示默认图。人工改判重新计算整帖状态，已删除的帖子不会恢复。

历史数据修复使用 [upgrade-moment-publish-status.sql](upgrade-moment-publish-status.sql)。先在同一会话设置本批动态主键范围，例如 `SET @start_id = 1, @end_id = 10000;`，再执行脚本。仅修复历史纯图片全拒绝且已完成的动态，重复执行同一批次安全。
- 房间创建、房间列表和关注列表按资源状态展示。封面未通过时读取房间设置的 `defaultRoomCoverKey`，后台代建未上传封面时保留空值。后台审核列表仍可查看待审原图。

## 重试与上线

业务事务提交后投递机审，App 每 15 秒扫描最多 50 条到期记录。领取租约为 90 秒。服务不可用或任务失败后分别等待 15、30、60、120 秒，连续五次失败标为 `UNAVAILABLE`。人工可以在任意阶段决定，机审补偿不会覆盖人工结论。

存量库先看[升级清单](upgrade-2026-12-16.md)，检查[机审租约字段](upgrade-review.sql)，再分段执行[人工优先增量](upgrade-review-priority.sql)。暂停旧版写入及调度，确认 `unmatched_requests` 为 0 后再提交回填。新库使用 [media.sql](media.sql) 和 [user-setting.sql](user-setting.sql)。存量库禁止整份重跑初始化脚本。App 与后台都应使用新版 Core。

## 反馈附件

登录与注册问题使用 `POST /app/media/images/upload-anonymous?scene=LOGIN_FEEDBACK`，可选传凭证。其他反馈必须登录，使用 `POST /app/media/images/upload?scene=FEEDBACK`。两者使用独立的场景和目录，在 `media_resource` 登记图片或视频。提交[问题反馈](feedback.md)时按场景和对象键批量确认附件存在，不校验上传账号或资源状态，不修改资源。不创建审核单，不进入机审补偿或人工审核，不设附件有效期。
