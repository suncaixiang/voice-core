# 用户实时在线

实时状态只看 Redis。MySQL 的 `last_login_at`、`last_online_at`、`last_offline_at` 只在边沿写入，心跳不写库。时钟用 Redis `TIME`，Java 不把本机时间当 score。

成员是 8 位用户号 `user_account.user_id`，不是账号表主键。

## 键

前缀默认 `{presence}:`。hash tag 预留 Cluster，当前单机无害。

| 键 | 类型 | 含义 |
|---|---|---|
| `{presence}:users` | ZSET | member=userId，score=该用户所有有效连接里最大的截止 Unix 毫秒 |
| `{presence}:order` | ZSET | member=userId，score=本次上线序号。全站在线名单按序号倒序读取 |
| `{presence}:sequence` | String | 原子递增的上线序号，即使同一毫秒多人上线也能区分顺序 |
| `{presence}:user:{userId}:connections` | ZSET | member=connectionId，score=该连接截止 Unix 毫秒 |
| `{presence}:conn:{connectionId}` | Hash | `userId`、`sessionId`、`instanceId` |
| `{presence}:kick` | Pub/Sub | 顶号和退出踢人 |
| `{presence}:push` | Pub/Sub | 业务出站帧。只推送，不关连接，不改 TTL |

连接 Hash 和连接 ZSET 带 PEXPIRE，与连接有效期相同。过期成员不计入 `ZCOUNT`。

## 在线索引与连接操作

写入脚本通过 `redis.call('TIME')`、Redisson 查询通过服务端 `time()` 得到 `nowMs`，`expireAt = nowMs + ttlMs`。

**connect**：校验 `auth:app:user:{userId}` 仍是本次 sessionId。清掉已到期连接后 ZADD 新连接，写 Hash，用户 score 取连接 ZSET 最大值。连接集从空变为非空时返回 `BECAME_ONLINE`，写 `last_online_at`。

**heartbeat**：Hash 里的 userId、sessionId 必须与本次一致；连接仍在 ZSET 且 score≥now；当前登录会话仍是这个 sessionId。任一失败返回 `REJECT`，不 ZADD。成功则刷新该连接 score 和用户 max score。顺带读取 `{rooms}:user:<userId>` 的 `joined` 字段是否存在，未确认进房就跳过房间续期。存在时再由独立脚本复核登录、房间、确认状态、关闭标记和截止时间。判断不依赖本机路由，客户端 ping 和 pong 保持不变。

**disconnect**：只 ZREM 当前 connectionId，删对应 Hash。找不到成员则空操作。连接集为空则从全局集合去掉，返回 `BECAME_OFFLINE` 写 `last_offline_at`。禁止按用户删掉全部连接，除非 logout/顶号。

**invalidate** 在同一个 Lua 脚本内核对当前登录。退出时已有新登录，或顶号时新登录不再是当前登录，均忽略迟到请求。同一账号每次取 128 条连接，批量移除失效成员后只跳过保留的成员。整个操作仍在一次 Lua 内完成，最后按剩余连接重算到期时间。最后一条在线连接消失才写下线时间。按被移除的登录去重发布 userId|旧登录编号|TARGET_REPLACED 或 TARGET_LOGOUT，订阅端只关闭匹配的旧登录。

**cleanup** 每批从最早到期的位置读取候选，Lua 用 `ZMSCORE` 复核截止时间，跳过已续期和已移除的账号。若仍有活跃连接，只修正截止时间。确实离线时，批量删除全局有效期和上线序号，再分批写 `last_offline_at`。

默认每批 500 人，单批最多 1000 人。按候选数判断是否满批。每轮最多 20 批，累计用时达到 100 毫秒后停止发起下一批。已发出的 Redis 和数据库操作会执行完，剩余候选留待下轮处理。`online-scan-limit` 只限制在线列表查询。

**batchIsOnline**：通过 Redisson 分批读取 `{presence}:users` 的 ZMSCORE，与 Redis 时间比较。Redis 失败抛 `PRESENCE_UNAVAILABLE`（50301），不准把全员标成离线。

**countOnlineUsers**：`ZCOUNT users now +inf`。

## App 全站在线名单

[`POST /app/user/online`](../../voice-app/voice-app-web/docs/online-users.md) 使用上线序号翻页。原 `listOnlineUserIds(offset, limit)` 按有效期取号，继续供已有调用使用。该顺序随心跳改变，不用于 App 翻页。

- 首条连接上线时，登记连接的同一个 Lua 脚本分配新序号。重叠连接和有效心跳保留已有序号。最后一条连接断开、登录失效或过期清理时同步移除排序记录。
- `PresenceRedis.recentOnline` 按上一页位置排他读取更早的序号，使用原子批次复核上线序号与心跳截止时间。过期、离线和重新上线的旧位置只推进游标。每批最多 52 个位置，每次请求最多查 5 批。达到上限时，客户端可以按返回的游标继续翻页。
- 账号按候选用户号批量查询，排除查看人、封禁和注销账号。按最终页匹配启用国家的国旗，无需查询房间。
- 查看人的用户号和账号状态来自同一次登录校验。账号正常时按页批量读取关注关系，沿用动态列表的关注按钮规则。双方账号正常且查看人尚未关注对方时返回 `followable=true`，包括可以回关的用户。查看人资料未完成时跳过关系查询，整页返回 `followable=false`。

**发布顺序**为使用同一版 Core 先构建并更新全部 WebSocket 实例，再更新 App 服务。旧连接在升级后的首次有效心跳补入排序，补入顺序以首次有效心跳为准。旧实例退出后建议等一个心跳周期再开放列表。无需执行 SQL、清空 Redis 或变更客户端心跳协议。

## 写入 MySQL 的时机

- `last_login_at`：HTTP 登录签发新会话成功时写一次。游客、三方、顶号都写。刷新 Token、WS 握手、心跳不写。
- `last_online_at`：connect 返回 `BECAME_ONLINE`。同设备重连重叠时不写。
- `last_offline_at`：disconnect / cleanup / 退出 / 顶号返回 `BECAME_OFFLINE`。还有别的有效连接时不写。

## 配置

`voice.presence`：

| 项 | 默认 |
|---|---|
| heartbeat-interval | 30s |
| connection-ttl | 90s |
| cleanup-interval | 30s |
| cleanup-batch-size | 500 |
| cleanup-max-batches | 20 |
| cleanup-budget-ms | 100 |
| kick-channel | presence:kick（实际频道 `{presence}:kick`） |
| online-scan-limit | 10000 |
| redis-key-prefix | `{presence}:` |
