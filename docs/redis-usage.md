# Voice 项目 Redis 使用清单

覆盖 voice-common、voice-core、voice-app、voice-admin、voice-websocket 的生产代码。下文时间、阈值和键前缀均按仓库默认配置列出，部署可覆盖。未连接线上实例，无法据此推断实际键数、流量、内存、持久化或淘汰策略。尖括号表示变量，`{presence}` 和 `{rooms}` 中的花括号是实际键名的一部分。

## 1. 哪些服务在读写

| 仓库 | 业务入口 | Redis 职责 |
|---|---|---|
| voice-common | [RedisConfig](../../voice-common/voice-common-redis/src/main/java/com/voice/infrastructure/config/RedisConfig.java)、[RedisObjectCache](../../voice-common/voice-common-redis/src/main/java/com/voice/infrastructure/redis/RedisObjectCache.java)、[DistributedLockExecutor](../../voice-common/voice-common-redis/src/main/java/com/voice/infrastructure/redis/DistributedLockExecutor.java)、[RedisBatch](../../voice-common/voice-common-redis/src/main/java/com/voice/infrastructure/redis/RedisBatch.java)、[RedisScripts](../../voice-common/voice-common-redis/src/main/java/com/voice/infrastructure/redis/RedisScripts.java) | 建立连接，封装对象缓存、分布式锁、任务游标、脚本执行 |
| voice-core | 用户、配置、房间模块 | 实现 App 认证、在线索引、配置读取、房间会话和后台任务。由引用它的服务进程执行 |
| voice-app | [RoomSessionInterceptor](../../voice-app/voice-app-web/src/main/java/com/voice/app/module/room/RoomSessionInterceptor.java)、[RoomCleanup](../../voice-app/voice-app-web/src/main/java/com/voice/app/module/room/RoomCleanup.java)、[MomentFacade](../../voice-app/voice-app-service/src/main/java/com/voice/app/module/moment/facade/MomentFacade.java) | 通过 Core 校验登录和房间身份、读取动态作者在线状态、清理过期成员及触发 RTC 撤权。未发现独立 Redis 客户端 |
| voice-admin | [AdminAuthFilter](../../voice-admin/voice-admin-web/src/main/java/com/voice/admin/web/auth/AdminAuthFilter.java)、[AdminSessions](../../voice-admin/voice-admin-service/src/main/java/com/voice/admin/auth/AdminSessions.java)、[PermissionCacheInvalidator](../../voice-admin/voice-admin-service/src/main/java/com/voice/admin/support/PermissionCacheInvalidator.java) | 单独管理后台认证、失败次数和权限缓存。配置变更及房间解散复用 Core |
| voice-websocket | [PresenceCleanupScheduler](../../voice-websocket/src/main/java/com/voice/websocket/presence/PresenceCleanupScheduler.java)、[RoomRouteSynchronizer](../../voice-websocket/src/main/java/com/voice/websocket/presence/RoomRouteSynchronizer.java)、三个频道监听器 | 通过 Core 登记连接、心跳、下线。直接订阅频道并读取用户的房间索引，实际 Socket 保存在各进程内 |

### 共用方式

- [RedisConfig](../../voice-common/voice-common-redis/src/main/java/com/voice/infrastructure/config/RedisConfig.java) 读取 `spring.data.redis`，配置 Redisson 单服务器模式、数据库编号、超时、可选 TLS 和认证。默认 `StringCodec`，启用脚本缓存。配置对象使用 [CacheValueCodec](../../voice-common/voice-common-redis/src/main/java/com/voice/infrastructure/redis/CacheValueCodec.java) 提供的类型化 JSON 编解码器。
- `RBucket` 存单值，`RAtomicLong` 存计数和版本，`RMap` 对应 Hash，`RSet` 存集合，`RScoredSortedSet` 和 `RLexSortedSet` 对应有序集合。分数分别表示截止时间、加入时间、上线序号或下一次执行时间，不能混用。
- 普通 `RBatch` 减少往返。`IN_MEMORY_ATOMIC` 用于一批固定命令需要一致结果的场景。先取候选再复核时，仅复核批次具备原子性。依赖中间判断的多键写入用 Common 的 `RedisScripts` 执行 Lua。
- `RLock.tryLock()` 处理跨数据库或外部服务的互斥，结束时仅持锁线程释放。`RTopic` 在不同实例间发送实时消息。项目自己的 `RedisBatch.scan` 是数据库任务分页工具，与 Redisson `RBatch` 和 Redis `SCAN` 无关。

## 2. App 登录及游客注册

入口为 [SessionManager](../voice-core-user/src/main/java/com/voice/user/manager/SessionManager.java)、[LoginSessions](../voice-core-user/src/main/java/com/voice/user/manager/LoginSessions.java)、[LoginSessionScripts](../voice-core-user/src/main/java/com/voice/user/manager/LoginSessionScripts.java)。除游客锁外，下表省略 `auth:app:` 前缀。

| 键 | 类型 | 用途和生命周期 |
|---|---|---|
| `user:guest-lock:<deviceId>`（完整键） | RLock | 同设备游客登录、转正与注销共用设备锁，未拿到锁返回繁忙 |
| `user:<userId>` | String | 当前登录编号。新登录替换旧登录，默认会话期 30 天 |
| `session:<sessionId>` | Hash | 账号、设备、平台、当前及上一枚访问令牌哈希、刷新令牌哈希、活跃和过期时间。按会话期续期 |
| `access:<hash>` | String | 访问令牌映射到登录编号，默认 30 分钟。刷新后上一枚最多保留 120 秒，受原剩余时间限制 |
| `refresh:<hash>` | String | 刷新令牌映射到登录编号，初始默认 30 天，轮换后受会话剩余时间限制 |
| `refresh-used:<hash>` | String | 记录使用时间、登录编号和 AES-GCM 加密的刷新结果。默认保留 24 小时，同一请求可在 60 秒内复用仍然有效的结果，已再次轮换时返回 `40906` |
| `refresh-rate:<sessionId>` | 计数器 | 按会话限制刷新频率，默认每分钟 30 次 |
| `revoked:<hash>`、`revoked-refresh:<hash>` | String | 主动撤销等路径的失效标记，按配置的会话时长保留 |

登录时清理旧会话并建立索引。只读认证由 [LoginSessionReader](../voice-core-user/src/main/java/com/voice/user/manager/LoginSessionReader.java) 先定位登录编号，再以 Redisson 原子批次复核令牌映射、撤销标记和会话字段，校验当前令牌或宽限期内的上一枚令牌。续期脚本用 `HMGET` 一次读取校验字段。默认每 5 分钟最多续期一次，间隔内只校验，达到间隔才更新活跃时间与相关有效期。配置 `renewal-interval: 0s` 可逐次续期。[LoginTokenRefresh](../voice-core-user/src/main/java/com/voice/user/manager/LoginTokenRefresh.java) 沿用原子脚本，先处理已用令牌、重放和频率限制，再轮换索引。[RefreshRetryCodec](../voice-core-user/src/main/java/com/voice/user/manager/RefreshRetryCodec.java) 只编解码短期重试结果。退出时核对登录编号，旧设备迟到的退出不能删除新登录。令牌索引使用哈希，刷新幂等值含密文，运维排查时不要导出值。

## 3. 运营后台

入口为 [AdminRedisKeys](../../voice-admin/voice-admin-service/src/main/java/com/voice/admin/support/AdminRedisKeys.java)、[AdminSessions](../../voice-admin/voice-admin-service/src/main/java/com/voice/admin/auth/AdminSessions.java)、[AdminAuthFilter](../../voice-admin/voice-admin-web/src/main/java/com/voice/admin/web/auth/AdminAuthFilter.java)、[AdminMenuServiceImpl](../../voice-admin/voice-admin-service/src/main/java/com/voice/admin/system/service/impl/AdminMenuServiceImpl.java)。下表省略 `auth:admin:`。

| 键 | 类型 | 读写方式 |
|---|---|---|
| `token-v2:<hash>` | String | 后台身份和版本，2 小时有效。成功请求按过滤器规则续期，已撤销令牌不能被续期恢复 |
| `user-z:<userId>` | ZSet | 分数为令牌到期时间。签发、续期与令牌一起原子更新，签退核对索引归属后删除 |
| `login-fail:<username>:<ip>` | RAtomicLong | 原子批次首次创建带 10 分钟有效期的零值再自增。达到 5 次后拦截，继续失败不延长窗口，成功清除 |
| `perm:<userId>:db:<version>` | String | 权限集合缓存 60 秒。先读数据库版本，再用相同版本查询和回填，权限修改在数据库事务内递增版本 |

后台令牌和 App 令牌独立。后台账号状态和授权版本仍需查询数据库，Redis 中存在令牌不代表拥有操作权限。

## 4. 配置缓存

| 键基名 | 代码 | 内容 |
|---|---|---|
| `config:countries` | [CountryCache](../voice-core-config/src/main/java/com/voice/config/cache/CountryCache.java) | 国家列表 |
| `config:banners:<placement>` | [BannerCache](../voice-core-config/src/main/java/com/voice/config/cache/BannerCache.java) | 指定展示位启用的 Banner |
| `config:user-setting` | [UserSettingCache](../voice-core-config/src/main/java/com/voice/config/cache/UserSettingCache.java) | 用户业务设置 |
| `config:room-setting` | [RoomSettingServiceImpl](../voice-core-room/src/main/java/com/voice/room/service/impl/RoomSettingServiceImpl.java) | 建房默认值和房间封面。管理员新增按数据库当前上限校验 |
| `user:sensitive-words` | [SensitiveWordCache](../voice-core-config/src/main/java/com/voice/config/cache/SensitiveWordCache.java) | 敏感词列表 |

[RedisObjectCache](../../voice-common/voice-common-redis/src/main/java/com/voice/infrastructure/redis/RedisObjectCache.java) 先读 `<key>:version`，版本为 0 使用原键，后续使用 `<key>:v<版本>`。未命中回源数据库，默认缓存 10 分钟，空列表可以缓存，null 不回填。修改事务提交后递增版本并删除上一版，旧请求晚到只能回填旧版本。版本计数没有业务 TTL。读取异常向上抛出。提交后提升版本失败按键合并，1、5、30 秒后有限重试，进程重启会丢失本机重试。若版本已经提升，清理上一版失败时记录告警并等待过期。

同实例按完整版本键和类型合并未命中。等待者收到完成信号后重新定位版本，避免共享可变对象。事务中未命中时直接读库，不等待回填或写入共享缓存。注册、关注名额和管理员上限从数据库实时读取。

敏感词增删改事务提交后，先使原缓存失效，再向 `{presence}:sensitive-words` 发布刷新信号。通知失败单独按 1、5、30 秒重试，不重复推进缓存版本。各 WebSocket 实例向本机所有登录连接发送 `sensitive_words_changed`。客户端用 `POST /app/sensitive-words/list` 获取完整词表，不传缓存版本。

## 5. 全站在线状态

入口为 [PresenceStore](../voice-core-user/src/main/java/com/voice/user/manager/PresenceStore.java)、[PresenceRedis](../voice-core-user/src/main/java/com/voice/user/manager/PresenceRedis.java)、[PresenceScripts](../voice-core-user/src/main/java/com/voice/user/manager/PresenceScripts.java)、[UserPresenceServiceImpl](../voice-core-user/src/main/java/com/voice/user/service/impl/UserPresenceServiceImpl.java)。下表省略 `{presence}:`。

| 键 | 类型 | 用途 |
|---|---|---|
| `conn:<connectionId>` | Hash | 记录用户、登录编号、WebSocket 实例，默认 90 秒过期 |
| `user:<userId>:connections` | ZSet | 单账号连接集合，分数为每条连接的截止毫秒，键随心跳续期 |
| `users` | ZSet | 用户分数取其连接最晚截止时间，用来查是否在线、人数、分页和到期候选 |
| `order` | ZSet | 用户按首次上线序号排列，最近上线列表按序号倒序翻页 |
| `sequence` | RAtomicLong 对应的整数值 | 通过 Lua 内 INCR 分配上线序号，多连接重叠时不重复排序 |

1. WebSocket 建连和心跳核对 `auth:app:user:<userId>`。默认每 30 秒心跳，连接有效期 90 秒。连接成功、续期和断开时同步维护用户索引；最后一条连接消失才算下线。
2. 在线判断按每批最多 500 个用户查分，截止时间大于等于 Redis 当前时间算在线。最近上线页先取序号，再用原子批次复核序号和心跳，旧位置只推进游标。动态、个人主页、在线名单等复用这套状态。
3. WebSocket 默认每 30 秒清理，每批取 500 个候选，单批上限 1000。每轮最多 20 批，累计 100 毫秒后不再启动下一批。Lua 用 `ZMSCORE` 复核并跳过重连用户，批量移除离线用户的截止时间和上线序号。全局集合依赖主动清理，单连接 TTL 不会自动删除其他集合中的成员。本机 Socket 超时另行处理。
4. MySQL 只记录上线、下线等业务时间。Redis 查询失败返回在线服务不可用，不能把用户全部展示成离线。

## 6. 房间

房间键统一由 [RoomRedisKeys](../../voice-common/voice-common-redis/src/main/java/com/voice/infrastructure/redis/RoomRedisKeys.java) 定义。下表省略 `{rooms}:`，`<r>` 为七位 roomNo，`<u>` 为用户号。

- [RoomSessionStore](../voice-core-room/src/main/java/com/voice/room/service/impl/RoomSessionStore.java) 维护会话与心跳。[RoomRoleCache](../voice-core-room/src/main/java/com/voice/room/service/impl/RoomRoleCache.java) 管理房主和管理员，[RoomAccessCache](../voice-core-room/src/main/java/com/voice/room/service/impl/RoomAccessCache.java) 管理房间准入方式。
- [RoomRoster](../voice-core-room/src/main/java/com/voice/room/service/impl/RoomRoster.java) 读取名单，[RoomSnapshots](../voice-core-room/src/main/java/com/voice/room/service/impl/RoomSnapshots.java) 获取在线会话与头像，[RoomOnlineIndex](../voice-core-room/src/main/java/com/voice/room/service/impl/RoomOnlineIndex.java) 负责在线列表翻页与空房复核。
- [RoomEventDelivery](../voice-core-room/src/main/java/com/voice/room/service/impl/RoomEventDelivery.java) 发布房间变更。[RoomCleanupStore](../voice-core-room/src/main/java/com/voice/room/service/impl/RoomCleanupStore.java) 负责关闭和过期回收，[RoomRtcRevoker](../voice-core-room/src/main/java/com/voice/room/service/impl/RoomRtcRevoker.java) 负责即时及补偿撤权。

| 键 | 类型 | 用途与回收方式 |
|---|---|---|
| `<r>:owner` | String | 房主用户号，用于判定身份和名单排序，缺失时从房间表回填 |
| `<r>:access` | String | 公开房或密码房。切换准入方式时仅删除此键，进房申请或确认时按需回填 |
| `<r>:closed` | String | 解散时通过 SETNX 写入 1，阻止进房、续期和重复广播。房间号不复用，保留标记 |
| `<r>:admins` | Set | 管理员用户号和 ready 标记。授权变更时原子删除集合并递增 `memberVersion`。回填不推进版本，空名单保留标记 |
| `<r>:blacklist` | Set | 拉黑用户号和 ready 标记，30 分钟过期。拉黑、解除后失效，同房冷读在本机合并，锁房复核后原子回填名单、标记及 TTL，按用户判断 |
| `<r>:kick:<u>:count` | 整数 | 本房当日被踢次数，按 Redis 时间计算到 UTC+3 次日零点的 TTL |
| `<r>:kick:<u>:lock` | String | 前三次分别禁入 3 分钟、30 分钟和 3 小时，均以 UTC+3 次日零点为截止上限。第四次起禁入至该零点 |
| `<r>:publish` | RLock | 同房间串行发布最新资料及角色变更，互斥期间未发出的任务保留重试 |
| `user:<u>` | Hash | 当前房间、登录编号、房间会话、RTC 编号、确认时间、验密通过标记。退出、切房、超时、解散时回收 |
| `user:<u>:join:<login>:<requestId>` | String | 同一登录下的进房请求幂等，默认 300 秒 |
| `<r>:members`、`<r>:order` | Hash、ZSet | 已确认成员的会话和加入时间、按加入时间排序的成员索引 |
| `heartbeat` | ZSet | 用户维度全局截止时间。待确认默认 30 秒，确认后默认 90 秒，超时由 App 清理 |
| `<r>:deadlines` | ZSet | 单房成员心跳截止时间，在线房间列表按有效分数统计 |
| `online` | ZSet | 有成员的房间，统一零分，按七位房间号字典序从随机位置绕回分页 |
| `<r>:version` | 整数 | 每次有序房间广播递增，供 WebSocket 去重和发现版本缺口 |
| `<r>:memberVersion` | 整数 | 成员、角色变更和解散时递增，只绑定名单游标。房间资料更新不影响名单翻页 |
| `<r>:password:<u>:fail`、`…:lock` | ZSet、String | 最近 1 小时失败尝试去重，第三次错误后锁定 1 小时。锁定前输对清零，改密不影响错误次数和锁定期限 |
| `<r>:closing` | Hash | 解散时从 members 原子改名，分批回收，最多保留 24 小时 |
| `heartbeat:revoke` | ZSet | RTC 撤权任务，分数为下次可执行时间。每批最多读取 20 条候选，按 Redis 时间逐条领取 10 秒。成功或凭证自然过期并过缓冲期后移除 |
| `rtc:limit:<appId>:regular`、`rtc:limit:<appId>:immediate` | RRateLimiter | 仅在配置 `voice.agora.rtc.revoke-qps` 大于零时使用，按声网应用跨实例共享，空闲 1 分钟过期。总额度为 1 时两路共用 regular，否则即时通道每秒预留 1 次 |

### 房间状态如何变化

- 房主、准入方式、管理员名单和黑名单在房间行锁内按需回填。解散时原子写入关闭标记，移除上述四个键。已确认会话和名单查询不依赖准入方式。
- 部署时同步切换处理房间和心跳的实例。旧版与新版的准入方式和解散标记存储位置不同，避免混跑。切换前完成进行中的解散清理，旧房间信息哈希不会由新版自动删除。
- 申请和确认在准入脚本内复核黑名单。已确认会话与黑名单在同一 Redisson 原子批次读取。房间心跳遇到名单缓存缺失会先回填，已拉黑的会话不再续期。
- 拉黑提交后按原房间会话强制离开，发送定向 `ROOM_BLACKLISTED`。对应的 RTC 撤权任务优先领取，失败交给原撤权队列。解除拉黑先完成原会话清理。
- 踢出时在同一脚本内复核操作人和目标会话、累计次数、设置禁入时间并清理目标，定向发送 `ROOM_KICKED`。申请、确认先检查冷却剩余时间，拒绝时不增加密码错误次数、不退出当前房间。原会话被清理后不可续签或续期。
- 资料和角色任务共用 15 秒数据库领取租约，按任务 ID 与本轮租约截止时间完成。角色广播核对最新管理员集合，忽略反向变更。通知重试只影响广播版本。
- 房间资料事件只推送发生变化的公开字段及新值。房内仍有人但 Redis 返回零订阅者时保留任务重试。WS 恢复订阅后向相关连接发送 `ROOM_SYNC_REQUIRED`，提醒客户端重新查询当前房间及详情和名单。
- 申请进房先核对身份、验密结果和尝试次数。房主、管理员免密。会话通过 `passwordVerified` 记录已验密，改密不影响本次确认。待确认期间不计入成员数，确认后写入成员、排序、有效期和在线房间索引并广播。
- [RoomSessionReader](../voice-core-room/src/main/java/com/voice/room/service/impl/RoomSessionReader.java) 通过 Redisson 原子批次读取会话、已确认成员、心跳和权限。过期时立即拒绝访问，退房写入由定时任务处理。
- 全站心跳只更新连接及在线索引。WebSocket 应答后查本机路由，无已确认房间时不发起房间 Redis 请求。房间服务独立校验房间号、登录、确认状态、关闭标记和有效期。续期被拒时重新校准该连接的路由，Redis 异常时保留路由等待下一次心跳。
- 名单和房间卡片使用 Redisson 批量查询。名单对管理员和房主一次批量查分，窗口从零开始时省略排名查询。普通卡片统计已确认成员，在线卡片额外按房内截止时间过滤。先取前 9 个头像候选，第二批复核顺序、成员和有效期。批次间换人可能暂时少展示头像。空房索引删除前再次原子确认。
- [RoomCleanup](../../voice-app/voice-app-web/src/main/java/com/voice/app/module/room/RoomCleanup.java) 默认每 3 秒触发。到期候选默认每批 200 人，每轮最多 10 批并受 100 毫秒预算限制。脚本复核截止时间后退房。RTC 工作线程逐条领取，一轮最多连续取批 10 秒，失败保留任务并退避。普通撤权按 `voice.agora.rtc.revoke-concurrency` 配置并发，默认 1。拉黑即时撤权使用独立线程。
- 解散先在数据库记录关闭任务，提交后以批量值 0 执行关闭脚本，立即停止准入、移走正式名单并广播一次。工作线程与定时补偿共用同一条关闭记录，领取成功后逐批核对用户当前房间并回收旧会话，每批通过一次 `HDEL` 清除对应待处理记录。重复执行可继续回收。解散状态可从数据库确认，实时成员和撤权任务无法单靠房间资料还原。

### Lua 入口清单

共 24 个可执行入口。共享片段不单独执行。慢调用和异常在 `RedisScripts` 中记录脚本路径、客户端耗时和执行结果，默认告警阈值为 20 毫秒。可用 JVM 参数 `-Dvoice.redis.slow-script-ms=20` 调整。

每项业务由独立的 `.lua` 文件执行。Java 类初始化时通过 `RedisScripts.load` 读取资源，将 `-- @include shared/文件名.lua` 声明的片段按原位置展开一次。共享片段只能定义公共逻辑，不能引用其他片段或分发多个业务操作。执行时仍是一次 Redis 脚本调用。调试时使用展开后的脚本，Redis 本身不会解析引用注释。

- App 登录（4 个） [issue](../voice-core-user/src/main/resources/lua/login/issue.lua)、[refresh](../voice-core-user/src/main/resources/lua/login/refresh.lua)、[renew](../voice-core-user/src/main/resources/lua/login/renew.lua)、[revoke](../voice-core-user/src/main/resources/lua/login/revoke.lua)
- 在线状态（5 个） [cleanup-expired](../voice-core-user/src/main/resources/lua/presence/cleanup-expired.lua)、[connect](../voice-core-user/src/main/resources/lua/presence/connect.lua)、[disconnect](../voice-core-user/src/main/resources/lua/presence/disconnect.lua)、[heartbeat](../voice-core-user/src/main/resources/lua/presence/heartbeat.lua)、[invalidate](../voice-core-user/src/main/resources/lua/presence/invalidate.lua)
- 房间会话、成员、资料及撤权（12 个） [admin](../voice-core-room/src/main/resources/lua/room/admin.lua)、[blacklist](../voice-core-room/src/main/resources/lua/room/blacklist.lua)、[info-changed](../voice-core-room/src/main/resources/lua/room/info-changed.lua)、[close](../voice-core-room/src/main/resources/lua/room/close.lua)、[confirm](../voice-core-room/src/main/resources/lua/room/confirm.lua)、[expire](../voice-core-room/src/main/resources/lua/room/expire.lua)、[heartbeat](../voice-core-room/src/main/resources/lua/room/heartbeat.lua)、[leave-by-login-session](../voice-core-room/src/main/resources/lua/room/leave-by-login-session.lua)、[join](../voice-core-room/src/main/resources/lua/room/join.lua)、[leave](../voice-core-room/src/main/resources/lua/room/leave.lua)、[prune](../voice-core-room/src/main/resources/lua/room/prune.lua)、[rtc-claim](../voice-core-room/src/main/resources/lua/room/rtc-claim.lua)
- 后台登录（3 个） [session-issue](../../voice-admin/voice-admin-service/src/main/resources/lua/admin/session-issue.lua)、[session-renew](../../voice-admin/voice-admin-service/src/main/resources/lua/admin/session-renew.lua)、[session-revoke](../../voice-admin/voice-admin-service/src/main/resources/lua/admin/session-revoke.lua)

## 7. 消息发布与订阅

| 默认频道 | 发布方 | 消费方及处理 |
|---|---|---|
| `{presence}:kick` | 登录失效清理脚本 | [PresenceKickListener](../../voice-websocket/src/main/java/com/voice/websocket/presence/PresenceKickListener.java) 按用户和旧登录编号关闭对应连接 |
| `{presence}:push` | [BizOutboxPublisherImpl](../voice-core-user/src/main/java/com/voice/user/service/impl/BizOutboxPublisherImpl.java) 经在线服务发布，以及房间踢出、拉黑退房脚本 | [PresencePushListener](../../voice-websocket/src/main/java/com/voice/websocket/presence/PresencePushListener.java) 向目标用户的本机连接推送 |
| `{presence}:push:room` | 进退房、角色变更、资料、拉黑及解散脚本 | [PresenceRoomListener](../../voice-websocket/src/main/java/com/voice/websocket/presence/PresenceRoomListener.java) 按房间和事件版本广播。版本跳跃时仅校准该房间的 Redis 成员和本机路由，重新订阅时由 [RoomRouteSynchronizer](../../voice-websocket/src/main/java/com/voice/websocket/presence/RoomRouteSynchronizer.java) 读取房间用户索引恢复路由 |

业务 Outbox 在数据库保存待发布记录，事务提交后投递，失败可重试。发布成功只能说明发布动作完成，不能确认终端收到。频道不保存可重放的消息历史，房间路由恢复也不会补发全部历史事件。

## 8. 分布式锁与定时任务

| 键 | 入口 | 作用 |
|---|---|---|
| `user:guest-lock:<deviceId>` | [SessionManager](../voice-core-user/src/main/java/com/voice/user/manager/SessionManager.java) | 同设备游客登录、转正和注销互斥 |
| `voice:register:quota:device:<摘要>`、`voice:register:quota:ip:<摘要>` | [RegistrationQuota](../voice-core-user/src/main/java/com/voice/user/service/impl/RegistrationQuota.java) | 完善资料时先锁注册设备，再锁注册 IP。取得两把锁后才开启用户库事务，按最新正式账号数量判断名额，事务完成后逆序解锁。前缀沿用 `voice.jobs.prefix` |
| `voice:im:register:user:<userId>` | [ImRegistration](../voice-core-user/src/main/java/com/voice/user/im/service/impl/ImRegistration.java) | 同一用户的即时注册与补偿互斥，补偿在锁内核对账号类型 |
| `voice:im:register:lock`、`voice:im:register:cursor` | [ImAccountServiceImpl](../voice-core-user/src/main/java/com/voice/user/im/service/impl/ImAccountServiceImpl.java) | 多实例互斥扫描待注册、注册失败及待删除的 IM 账户，每批最多 100 条 |
| `voice:relation:recalc:lock`、`voice:relation:recalc:cursor` | [UserRelationRecalcScheduler](../voice-core-user/src/main/java/com/voice/user/manager/UserRelationRecalcScheduler.java) | 默认每 10 分钟校准关注关系计数，每批 100 条 |

后两组使用 `voice.jobs.prefix`，默认 voice。处理数据库批次成功且仍持锁后，通过 CAS 推进游标；到末尾归零。游标丢失会导致从头扫描，注册与校准逻辑需允许重复执行。

## 9. 排查和容量评估

| 优先级 | 需要关注 | 原因和建议 |
|---|---|---|
| 高 | 实例隔离、内存淘汰和恢复 | 缓存、会话、在线索引与撤权队列的数据价值不同。核对生产 maxmemory、淘汰策略、持久化及故障切换。丢失会话可能要求重新登录，丢失房间索引需要重新进房，丢失撤权队列可能延迟回收 RTC 权限 |
| 高 | 各服务连接目标和频道 | App、Admin、WebSocket 需要在共享业务上指向一致的数据及前缀。Redis Pub/Sub 不按数据库编号隔离，跨环境仅切换 database 无法隔离频道。房间键前缀固定，优先核对实例边界 |
| 高 | 部署拓扑 | 现有代码使用单服务器模式和单节点 TIME。全站心跳脚本同时访问 `{presence}:` 和 `auth:app:`，直接切换 Cluster 会有跨槽风险。`{rooms}` 集中在同一槽，也需要评估热点 |
| 中 | 心跳成本和清理积压 | 监控 P95/P99、慢脚本、各到期集合中已过期的数量、RTC 最老待执行时间。结合清理积压和慢日志调整 `cleanup-batch-size`、`cleanup-max-batches`、`cleanup-budget-ms` |
| 中 | 无固定 TTL 的索引 | 关注长期增长的房间 owner、version、memberVersion、在线排序和任务游标。区分常驻版本、关闭标记和异常残留，不能统一删除 |
| 中 | 鉴权和列表往返 | 默认按 5 分钟间隔续期，在线查询另取 Redis 时间，房间预览分两批读取。先按接口测量调用次数和延迟，再决定是否调整续期频率或批次 |

批量查分和分批解散分别依赖 `ZMSCORE`、`HRANDFIELD`，已在 Redis 6.2.1 上回归。生产检查优先查看只读指标与明确业务键的类型、TTL 和集合大小，避免输出令牌、会话内容及用户标识。
