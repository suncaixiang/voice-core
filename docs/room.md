# 语音房

新建房间相关表使用 [`room.sql`](room.sql) 和 [`room-setting.sql`](room-setting.sql)。存量库先看[升级清单](upgrade-2026-12-16.md)。启动不跑迁移。业务时区 GMT+3。

背景只从运营图库选，不让用户上传。

## 密码房部署

房间密码使用 `password_hash` 和 `access_type`。旧版摘要包含密码版本，若已设置密码，升级后需由房主或管理员重新设置。所有 App 实例配置同一独立密钥 `VOICE_ROOM_PASSWORD_KEY`（建议由密钥管理服务生成 32 个随机字节并用 Base64 编码，配置值至少 32 个字符）。滚动部署完成后开放密码设置。密钥需要持久保存，更换会影响已有密码的校验。缺少密钥时设置和验密返回 `50304`，已有公开房仍可进入。

- `OPEN` 表示公开，`PASSWORD` 表示密码房。数据库只保存绑定房间号的 HMAC-SHA256 摘要。设置、改密、取消均由已确认的房主或管理员操作，在行锁内复核角色。切换公开房和密码房时仅删除 `access`，申请或确认进房时按需回填。仅修改密码时不清缓存。
- Redis 的 `{rooms}:<roomNo>:password:<userId>:fail` 保存最近一小时的失败请求编号，第三次错误写入同前缀的 `:lock`，从该次起锁一小时。改密不影响已累计的错误次数和锁定剩余时间。
- 房主和管理员免密。验密通过后，改密不影响本次申请在有效期内重试或确认。退出后重新申请使用当前密码。已确认会话继续续签。

## 表

| 表 | 含义 |
|---|---|
| `room_info` | 房间资料。`uk_room_no` 全局唯一不回收。`status` 为 `ACTIVE` / `DISSOLVED`。不建房主唯一索引，解散行留下作曾经建过的证据 |
| `room_background` | 运营背景图库。停用不删除 |
| `room_setting` | 单行全局配置，保存默认封面、管理员名额、上麦方式、排麦模式和麦位数 |
| `room_admin` | 管理员按 `room_no` 和 `user_id` 唯一。缺表时单独建表。旧表按实际字段分步使用[迁移脚本](room-admin-room-no.sql) |
| `room_follow` | 房间关注。边存 7 位 `room_no`，不存内部房间 ID。`uk_user_room` 一人一间唯一。取消关注物理删除。解散不级联删边 |

`background_key` 存图库 `object_key`，不存图库 id。已有房间默认 `ACTIVE`。和房间关联的边只存 `room_no`。

## 创建

只有 `REGULAR` + `NORMAL` 能当房主。资料未完成返回 `40310`。

客户端：这个房主只要有过房间（含已解散）就返回 `40903`。封面必填。

后台代建：只拦已有 `ACTIVE`。封面可空。无 `ACTIVE` 时可以再插一行。

房间名 4 到 30 个可见字符，简介最多 200 个。先按原文计长度，再替换屏蔽词。国家抄房主 `country_code`。房主之后改国家时同步其下所有房间，含已解散。默认公开，建房时从全局房间设置读取麦位数、上麦方式和排麦模式。`status` 写 `ACTIVE`。

房间号 7 位、首位非 0，避开靓号和保留前缀，碰撞重试。

封面须先 `scene=ROOM_COVER` 上传，资源状态为 `UPLOADED`。写入 `cover_key` 后打开审核，不写 `media_change_request`。封面机审通过即可展示原图，人工决定优先。未通过时返回房间设置中的默认封面地址，未配置时为空。

### 全局房间设置

1. 新库和存量库均在业务库执行 [room-setting.sql](room-setting.sql)。初始化 `room_setting.id=1`，每房管理员名额默认 10 人，12 麦、自由上麦、自动批准。已有旧版管理员人数约束的库须在发布前执行 [upgrade-room-setting-admin-limit.sql](upgrade-room-setting-admin-limit.sql)，保留当前配置并取消固定上限。
2. 存量库如有 `user_setting.default_room_cover_key`，再执行 [upgrade-room-setting-cover.sql](upgrade-room-setting-cover.sql) 迁移原封面。旧列保留供回滚，新版本不再读写。没有旧列的环境直接在后台配置。
3. 既有运营库执行 [upgrade-room-setting-menu.sql](../../voice-admin/docs/upgrade-room-setting-menu.sql)。新库由 [sys-rbac.sql](../../voice-admin/docs/sys-rbac.sql) 初始化。发布新版 App 和后台服务，按需授权房间设置查询、修改权限。
4. 默认麦位数按 `RoomSeatCount` 校验，支持 2、6、12、24。App 建房和后台代建均按当前配置初始化麦位，旧房间保持原值。默认封面按展示时的配置读取。保存后使 `config:room-setting` 缓存失效。
5. 任命管理员时，在房间行锁内读取人数和最新上限，房主不占名额。超过上限返回 `40904`。调低上限不撤销原任命，名单仍可查，重复任命和移除不受影响。

背景可选。有值时必须是启用中的图库 `object_key`。空则客户端用默认图。

## 列表与解散

首页和发现页共用 `POST /app/room/list`，仅展示 `ACTIVE` 房间。沿用创建顺序倒序的游标分页，保留空房。已有封面且审核通过时展示原图，待审或拒绝时使用默认封面。代建未上传时返回空。

只有 `POST /app/room/list` 可以传 `countryCode`。未传、`null`、空串和纯空白都查全部，不按登录资料设置默认值。非空时去掉首尾空白，将两位英文字母统一为大写，按 `room_info.country_code` 和 `ACTIVE` 状态筛选后再分页。筛选依据是房间国家，国旗配置不影响匹配。切换或清除国家时客户端重新拉取首屏。

新库使用 `room.sql` 中的 `idx_room_country_status_id`，存量库可按需执行 [国家筛选索引脚本](upgrade-room-country-index.sql)。原 `idx_status_id` 继续用于查询全部国家，无需修改字段或回填数据。

首页、发现页、在线房间和关注列表按 `room_info.country_code` 匹配启用国家的 `alpha2`。每个非空页读取一次国家缓存，App 将对应的 `flag_key` 转为 `countryFlagUrl`。国家停用或未配置国旗时保留房间和国家代码，国旗地址为空。后台更换国旗沿用国家缓存失效流程，无需更新房间表。

普通列表和关注列表通过 `roomNo` 按页关联在线状态。`RoomSnapshots` 先批量取各房间 `order` 的前 9 名，再用原子批次读取人数并复核顺序、成员和心跳，供客户端同时展示最多 3 张头像并本地轮播。人数与成员名单及进退房广播一致，申请未确认不计入，心跳超时由现有清理任务移除。头像候选额外核对心跳，已过期的成员不展示头像。空房无需初始化权限缓存。

默认每页 20 间房最多取 180 个候选用户号，最大每页 50 间房最多取 450 个。每页最多批量查询一次账号公开头像，仅选取 `user_id` 和 `avatar_key`，不返回房间成员身份信息。未查到账号、封禁、注销或无公开头像时跳过该图，人数不受影响。封面与头像按审核后的公开键展示。Redis 不可用时返回 `50304`，避免将异常当成无人在线。

房主可解散自己当前 `ACTIVE` 的房间，写成 `DISSOLVED` 并记下 `dissolved_at`。后台也按 7 位房间号解散。已解散不进客户端列表。客户端解散后不能再创建。关注边不随解散删除。解散时清理管理员关系和在线成员。

## 随机在线房间

`POST /app/room/online` 只要求登录。房间至少有一名已确认且仍在心跳有效期内的成员即可入选，角色和公开头像不影响入选。数据库按本批 `room_no` 复核 `ACTIVE` 状态，避免解散已提交但 Redis 清理尚未完成时仍能查到房间。

- 确认进房时向 `{rooms}:online` 有序集合添加房间号，同一间房只占一个位置。`{rooms}:<roomNo>:deadlines` 保存已确认成员的心跳截止时间，与全局心跳在同一脚本内更新。退出、切房、登录失效和超时清理都会删除成员位置，最后一人离房或房间解散时移除房间索引。
- `RoomOnlineIndex` 通过 Redisson 字典序集合按随机排名选起点，按七位房间号读取一圈。`RoomSnapshots` 仅对本批候选核对心跳、人数和头像。仅在有零人数候选时调用 `lua/room/prune.lua`，确认房内仍无成员后清理残留索引。游标保存起点与最后扫描的位置，房间离线不会使后续页发生偏移。用 Redis 当前时间统计有效成员，过期但尚未清理的房间不会展示。人数和头像取同一份快照，卡片按页打乱展示。
- 每批最多取 `size + 1` 个房间，遇到过期或解散的房间最多查 5 批。达到上限时返回已扫描位置，前端以 `nextCursor` 判断是否继续。仅为实际返回的房间批量加载图片。若升级期间旧实例在最后一人退房时遗漏新索引，在线列表查询会在确认成员数为零后清除残留。
- 发布时 App、WebSocket 和运营后台使用相同版本的 Core。建议先更新心跳处理，再开放新入口。存量会话在下一次有效心跳补齐索引，无需执行 SQL、扫描 Redis 或更改客户端心跳协议。

## 关注

收藏式关注，不记粉丝数、流水、红点和推送。边存 7 位 `room_no`。允许关注自己的房间。

只有 `REGULAR` + `NORMAL` 能**新**关注。资料未完成返回 `40310`，封禁返回 `40301`。房间不存在或已解散返回 `40400`。已关注再关注、未关注再取关都成功。取关时房间已解散仍删边。

「我关注的房间」只出 `ACTIVE`，按关注时间倒序，封面、国旗、在线人数和头像规则与首页相同。

「房间的关注人」登录即可查。房间不存在或已解散返回 `40400`。只出未注销账号，按关注时间倒序。不带回关注关系，不拉在线。

## 图库

后台维护。图片先 `scene=ADMIN` 上传，再把 `object_key` 写入图库。须能在 `media_resource` 查到。不提供删除，停用即可。客户端只拉启用中的图。

## 解散与在线状态

App、Admin 和 WebSocket 共用房间 Redis 及频道前缀。在线成员不落 MySQL。

App 进房和续签时，`voice.agora.rtc.app-id` 和 `voice.agora.rtc.app-certificate` 默认引用当前环境的 `voice.agora.chat` 同名配置。共用 IM 项目时无需重复填写。已有独立 RTC 项目配置时优先使用显式配置。请确认声网项目已启用发流权限校验。

App 的 `voice-profile-local.yml`、`voice-profile-test.yml` 和 `voice-profile-prod.yml` 在 `voice.agora` 下集中配置 IM 和 RTC。频道管理的 RESTful API Key 和 Secret 分别对应 `rtc.customer-id` 和 `rtc.customer-secret`。生产环境沿用独立的 `AGORA_RTC_CUSTOMER_ID` 和 `AGORA_RTC_CUSTOMER_SECRET`。缺少必要配置时进房和续签返回 `40901`。离房后按原频道与 RTC 用户编号撤权，失败进入重试队列。

已有库先执行 [增量 SQL](upgrade-reliability.sql)，新库使用 room.sql 和 relation.sql。App 解散要求房主已确认在本房。解散状态、close_pending、close_retry_at 及管理员关系在业务库同一事务内更新。提交后领取任务并关闭 Redis 房间。进房、确认和会话校验以业务库 ACTIVE 状态为准。失败后 30 秒可重新领取，App 定时任务每轮最多取 50 个房间，重复关闭不会增加版本。首次关闭原子标记解散、移走成员名单并广播。后续按批回收 `closing` 中仍属于本房的用户索引，已经切房的用户不受影响。回收期间旧房不能续期，临时名单保留最多 24 小时。后台和 App 使用相同的房间 Redis、频道前缀和业务库。

成员和管理员名单由 `RoomRoster` 通过 Redisson 批量读取。先取房主和管理员编号，再在同槽原子批次中复核角色集合并读取成员窗口、排名、人数与版本。角色变化时重试一次，Java 按房主、在线管理员、普通成员顺序组装，管理员名单保留离线账号。

房间 Lua 入口按操作拆分到 [lua/room](../voice-core-room/src/main/resources/lua/room)。`RoomMemberOp` 将每个操作映射到同名文件，加载时只展开其声明的 shared 片段。成员操作的第一个参数是广播频道，后面只传本次操作需要的参数。超时回收优先复用退房逻辑，用户索引缺失时单独删除残留心跳。密码尝试计数仅在 `join.lua` 中执行，与切房保持原子性。`confirm.lua` 核对会话和免密资格，已验密的申请无需重新验密，`RoomSessionReader` 通过 Redisson 原子批次读取当前登录、成员、权限、心跳和版本，恢复与指定会话校验都要求名单中的会话编号匹配。失效时恢复返回空，指定会话校验返回会话过期。查询不再主动退房，过期成员由心跳清理任务回收。旧名单游标不能跨版本复用。心跳清理每批默认 200 条，单轮最多 10 批，超过 100 毫秒不再启动下一批。

所有实例统一设置正整数。voice.room.confirm-ttl-ms 默认 30000，voice.room.member-ttl-ms 默认 90000，voice.room.request-ttl-seconds 默认 300，voice.room.cleanup-batch 默认 200，voice.agora.rtc.ttl-seconds 默认 300。WebSocket 和 App 的 member-ttl-ms 必须相同。
