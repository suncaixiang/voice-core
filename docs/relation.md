# 关注、好友、红点与 Outbox

新库手工初始化使用 [`relation.sql`](relation.sql)，其中包含删表语句。存量库按[好友表设计与升级](user-friend.md)建表、回填和核验。启动不跑迁移。业务时区 UTC+3。

## 表

| 表 | 含义 |
|---|---|
| `user_follow` | 每个方向的关注事实。`UNIQUE(follower_id, following_id)`。取关物理删除，拉黑时保留原记录并冻结为 `BLOCKED` |
| `user_friend` | 双方都是 `ACTIVE` 关注时各有一行。好友名单、好友动态和好友数校准使用该表 |
| `user_blacklist` | 本人发起的个人拉黑。任意方向存在时冻结双方关注，最后一方解除后恢复 |
| `user_follow_record` | 关注、取关流水。`record_type` 为 `FOLLOW` / `UNFOLLOW`。数量和红点在同一事务写入 |
| `user_statistics` | 关注数、粉丝数、好友数。自增 `id` 主键，`user_id` 唯一。注册时插入 0 行 |
| `user_red_dot` | `UNIQUE(user_id, red_dot_type)`。`latest_version` / `read_version` 默认 0 |
| `biz_outbox` | 出站帧。同事务写入，提交后发 Redis，失败留 `PENDING` |
| `user_setting` | 只加 `following_limit`（默认 1000）、`friend_limit`（默认 500） |

历史账号缺少统计行时，先核对好友表，再按[校准](#校准)补齐实际数量。已有关系的账号直接填零会影响名额判断。

## 关注、取关、移除粉丝

客户端字段和错误码见 [`voice-app` 的 relation.md](../../voice-app/voice-app-web/docs/relation.md)。

新关注要求双方都是 `REGULAR` 且状态为 `NORMAL`，锁定双方账号后复核。自己是游客返回 `40316`，封禁返回 `40301`，未完成资料返回 `40310`。目标已注销返回 404，游客、封禁或资料未完成统一返回 `40306`。校验关注上限，若对方已关注自己则再校验双方好友上限。新增关注通过 `UserRelationLimitService.forFollow()` 读取一次实时配置，展示使用缓存。

已关注：幂等返回，不写流水、不改数量、不写红点、不写 Outbox。

写关系前按 8 位用户号升序 `SELECT ... FOR UPDATE` 锁双方。锁内用读已提交再查黑名单、边和数量。同一事务插入或删除 `user_follow`，互关变化时成对增删 `user_friend`，插入 `user_follow_record`，再把双方三列整行写回。新关注接着写红点和出站帧。没有统计行或扣减会变成负数时，先按变更前的有效关注和好友名单重算基数。

首次拉黑时删除双方好友记录，保留被冻结的关注。双方都解除后按原关注记录还原好友时间和顺序，允许超过现行名额。冻结和恢复都不追加关注流水、好友红点或新增关注通知。

取关：删掉边并写 `UNFOLLOW` 流水，再减数量。没有边则成功，不写流水。不产红点、不通知对方。发起者封禁或资料未完成仍可取关；对方已注销仍可删边。

移除粉丝：删掉对方指向自己的边，同样写 `UNFOLLOW` 流水并减数量。没有这条边则成功。不产红点、不通知对方。发起者封禁或资料未完成仍可移除；对方已注销仍可删边。不能移除自己。

账号锁冲突时换一个新事务重试。仍失败返回 `40901`。关注、取关和移除粉丝成功只返回 `code=0`。

## 红点

`hasRedDot = latest_version > read_version`。未读数 `latest_version - read_version`。

已读：`read_version = LEAST(latest, GREATEST(read, requested))`。`requested > latest` 拒绝 `40000`。客户端不能造红点。

类型：`FOLLOWING`、`FOLLOWER`、`FRIEND`。只在新关注时 `latest_version` 加一。

## 校准

`UserRelationService.recalculate(userId)` 先锁这个 8 位用户号，按 `user_follow` 有效边重算关注数、粉丝数，按 `user_friend.user_id` 统计好友数。校准不写红点，不会重建好友名单。锁冲突按关注同一套重试，仍失败返回 `40901`。

App 的 `UserRelationRecalcScheduler` 每隔 10 分钟按 `user_account.id` 向后扫一批 100 人，`recalculateBatch` 单次最多 200 人。禁止一次加载全表。名单有差异时先按[好友表修复流程](user-friend.md#修复与回滚)处理。

## 注销账号

按用户号升序锁定本人及双向关联账号，每批最多 200 人。锁定后重新核对涉及的用户集合，若集合发生变化或出现锁冲突，回滚后重新获取，最多尝试三次。关注、取关、统计校准和注销共用账号行锁。

注销事务为每条被删除的单向关注记录一条 `UNFOLLOW` 流水，互关对应两条。清除双方名单中涉及注销人的好友记录和黑名单，清除本人红点，不更改其他人的红点，不产生新的关注通知。按剩余关系分批重算本人和关联用户的关注数、粉丝数与好友数，最后一条关系被删除时写零。第三方绑定、正式账号 IM 删除待办以及[房间清理](room.md#账号注销)与账号状态共同提交。

## Redis

本期 Redis 只用于：

| 键 / 频道 | 含义 |
|---|---|
| `{presence}:users` 等 | 在线状态，规则见 [`presence.md`](presence.md) |
| `{presence}:push` | 出站帧跨实例 Pub/Sub。载荷 `userId|{json帧}`，userId 为 8 位用户号 |

统计、关系、红点不以 Redis 为最终依据。第一期不做红点缓存。禁止 `KEYS` / 生产 `SCAN` 全库。

收发红点、关系变化不算心跳，不能代替 `ping`，推送失败也不能把人标离线。

## Outbox

1. 新关注同一事务插入 `biz_outbox`，`status=PENDING`。
2. App 在事务提交后立即按本次插入的主键领取并发送，不扫描待办列表。只有 `VoiceWebsocketApplication` 显式导入 `BizOutboxRetryScheduler`，每轮结束 15 秒后扫描到期的 `PENDING` 和租约过期的 `PROCESSING`。即时发送与各 WebSocket 实例共用条件领取，租期 60 秒，成功后按本次领取编号更新为 `SENT`。
3. 失败时回到 PENDING，首次等待 15 秒，之后指数退避，最长 900 秒。voice.outbox.batch-size 默认 100，voice.outbox.max-attempts 默认 8，达到上限标为 FAILED。处理故障后按单行主键和 FAILED 状态重置为 PENDING，清零 retry_count 并清空 next_retry_time。
4. 帧中 eventId 是出站记录主键的十进制字符串。同一事件重发沿用该值。SENT 表示已发布到 Redis，客户端重连仍应拉取业务状态。

出站 `type`：`red_dot_changed`、`user_relation_changed`、`user_followed`。版本字段 JSON 用字符串。
