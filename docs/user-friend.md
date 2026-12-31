# user_friend 好友表设计与上线手册

适用范围为已接入个人黑名单的 Voice 用户业务库。好友仍由两条有效关注决定。新增的 `user_friend` 保存双方各自可以直接查询的好友名单。**所有关系写入和名单维护都在同一业务库事务内完成。存量库必须回填并核对后，才能启用新版本。**

## 为什么单独存好友

原好友名单把 `user_follow` 自连接，筛选两个方向的 `ACTIVE` 记录，再关联账号。游标过滤和排序都要跨行计算 `GREATEST(created)` 和 `GREATEST(id)`，单条关注的索引无法直接给出这个顺序。组装非空页还会批量读一次账号和一次双向关系。好友动态和好友数校准也会重复判断互关。

新实现只在建立互关、恢复互关或离线重建时计算这两个值。在线写操作限定到已锁定的两个用户，好友名单可按本人和排序列直接取一页。原关注表仍负责方向、冻结和恢复。

| 方案 | 本人名单与分页 | 写入成本和恢复 |
|---|---|---|
| 每次从关注推导 | 反向匹配两条关注，按跨行表达式排序 | 只维护关注，无额外存储 |
| 每对好友存一行，按较小和较大用户号存储 | 查任意一方需要两个查找方向，跨方向列表要合并排序 | 每对写一行 |
| **采用双方各存一行** | `WHERE user_id = ?` 即可定位名单、统计和分页 | 每对两行，增删必须同事务，支持从原关注重建 |

若有 P 对有效好友，表中有 2P 行，且不超过有效关注记录总数。每次互关发生或解除会多执行一条双行写入或删除并维护索引。单向关注变动不写好友表。上线前要评估存储、二级索引、日志量、锁等待和回填耗时。实际性能以目标 MySQL 的执行计划与压测为准。

## 数据约束与表结构

- `user_follow` 记录谁关注谁。对不同用户 A 和 B，仅当 A→B 和 B→A 均存在且均为 `ACTIVE` 时，`user_friend` 同时存在 (A,B) 和 (B,A)。没有互关时两行都应不存在。任一方拉黑即冻结现有关注，解除最后一条拉黑才恢复。
- `user_friend` 只存当前有效好友。两行的 `friend_at` 与 `sort_follow_id` 相同。双向完整性由事务和核对脚本保证，唯一键约束单个方向。没有额外好友申请、确认、软删除、冻结状态或独立编辑入口。
- `user_statistics.friend_count` 是名额与资料展示用快照。对任意用户 U，应等于 `COUNT(*) FROM user_friend WHERE user_id = U`。不累加对端方向，也不除以二。
- `user_follow_record` 继续记录关注和取关动作。黑名单源数据仍在 `user_blacklist`。不复制用户资料、在线状态、红点版本或账号状态到好友表。

建表以 [upgrade-user-friend.sql](upgrade-user-friend.sql) 为准，新库 [relation.sql](relation.sql) 使用同一结构。与用户库一致使用 InnoDB、`utf8mb4_0900_ai_ci` 和 UTC+3。

| 字段 | 类型 | 用途 |
|---|---|---|
| `id` | BIGINT 自增主键 | 数据库存储标识，重建后可变，不下发 |
| `user_id` | CHAR(8) | 名单所属用户的业务号，保留前导零 |
| `friend_user_id` | CHAR(8) | 对端用户业务号，关联 `user_account.user_id` |
| `friend_at` | DATETIME | 两条关注的较晚时间，用于展示和排序 |
| `sort_follow_id` | BIGINT | 两条关注的较大主键，同秒排序和兼容旧游标 |
| `created` / `modified` | DATETIME | 数据库维护本行创建、更新时间，不能替代成为好友的时间 |

所有列非空。`uk_user_friend(user_id, friend_user_id)` 防重复，支持按用户对定位和动态作者匹配。`idx_user_friend_page(user_id, friend_at, sort_follow_id)` 支持按本人倒序翻页。`idx_friend_user(friend_user_id)` 用于注销时查找其他人名单里的本人。`chk_user_friend_distinct` 禁止自己成为自己的好友。账号存在性、权限和两条关注的有效性沿用 Core 事务校验。

### 游标兼容示例

假设 A→B 的关注编号为 17、时间为 10:03:00，B→A 的编号为 21、时间为 10:02:00。两个方向都存 `(10:03:00, 21)`。两个最大值独立计算，不能假定最大编号对应最晚时间。本人同一秒还有排序编号 19 的另一位好友时，使用旧游标 `(10:03:00, 21)` 继续向后翻，编号 19 仍能被取到。

```sql
-- 下一页沿用旧游标的两个分量，首页省略游标条件。
WHERE f.user_id = ?
  AND (f.friend_at < ? OR (f.friend_at = ? AND f.sort_follow_id < ?))
ORDER BY f.friend_at DESC, f.sort_follow_id DESC
LIMIT ?
```

同一名用户的不同好友对不会共享同一条关注主键，因此第二排序列足以打破同秒并列。解除拉黑和脚本重建都复用原关注记录，不改变列表位置。主动取关后再关注产生新主键，按新互关重新排序。翻页间若关系本身发生变化，列表仍按每次查询时的有效好友返回。

## 写入与并发

关注、取关、移除粉丝按 8 位用户号升序锁双方账号，使用 `READ_COMMITTED`，在锁内复核账号、黑名单、关注方向和统计基数。拉黑与解除使用相同账号锁顺序。双方同时关注时，后取得锁的事务可见已提交的反向关注，负责一次性写两行。所有新增好友均在写完关注后读取数据库中的时间和主键，避免 Java 时间精度或主键分配顺序导致游标不一致。

| 操作 | 原始关注和限制 | 好友记录 | 双方好友数及副作用 |
|---|---|---|---|
| A 首次关注 B，B 没关注 A | 增加 A→B | 无 | 各不变，按原流程写关注流水、关注和粉丝红点、出站帧 |
| B 回关 A | 校验 B 的关注上限和双方好友上限，再插 B→A | 新增两行 | 各 +1，沿用双方 `FRIEND` 红点及原有通知 |
| 重复关注、取关不存在的边、重复移除 | 无实际关系变化 | 无操作 | 不重复统计、记流水或通知 |
| A 取关 B | 删 A→B，保留 B→A（若存在） | 原为好友时删两行 | 原为好友时各 −1，仅按删除方向记 `UNFOLLOW` |
| A 移除粉丝 B | 删 B→A，保留 A→B（若存在） | 同上 | 同上，关注数和粉丝数按原关注方向扣减 |
| 首次拉黑 | 冻结双方实际存在的关注，保留编号和时间 | 原为好友时删两行 | 仅原好友各 −1，沿用黑名单事件 |
| 相互拉黑后只解除一方、第二方加黑 | 保持冻结 | 无操作 | 不重复扣减或提前恢复，实际黑名单变化仍发布原事件 |
| 最后一方解除 | 原 `BLOCKED` 变回 `ACTIVE` | 原为双向时按原排序值补两行 | 原好友各 +1，允许恢复后超过现行上限，不补发关注通知 |
| 注销任意一方 | 清除所有方向的关注、黑名单及本人红点 | 同时按本人和对端列清除 | 按剩余关系重算受影响用户，含零值，仅为实际删除的关注记流水 |

1. 新关注继续要求双方为状态正常的正式账号。`UserRelationLimitService.forFollow()` 读取一次实时上限，默认关注 1000、好友 500。双方好友名额只在将形成互关时检查，失败时整次关注不写入。互动受限、重复请求和游客权限沿用各入口校验。
2. 统计行缺失或本次扣减会导致负数时，在变更**之前**从有效关注和本人好友名单计算基数。真实边变更后，按增量写回双方三项数量。好友建立或解除由 `FriendshipWriter` 核实影响行数恰为 2。缺一行、唯一键冲突、出站写入失败或事务内监听失败均回滚，禁止吞错或用 `INSERT IGNORE` 掩盖差异。
3. 关注、取关、移除粉丝和单人校准沿用锁冲突换事务重试，含首次最多三次。拉黑沿用现有用户库事务。没有新增 Redis 锁、异步双写或独立补偿事件。
4. 注销预取本人、双向关注和黑名单涉及的用户，按用户号排序分批锁定，每批最多 200，锁内再核对集合。如果集合变化或锁冲突，重新获取后重试，最多三次。有效好友均来自关注，已包含在锁定集合内。清除双向好友后再聚合，任一步失败随注销事务回滚。

## 查询链路和改动清单

| 入口或组件 | 改动及保留的行为 |
|---|---|
| `GET /app/user/friend` | `UserRelationController → RelationFacade → UserRelationServiceImpl.listFriend → UserFriendMapper.listFriend`。Facade 从登录上下文取本人，Core 先读 `FRIEND` 红点，再按本人查好友并关联账号，返回昵称、头像键、关系时间和固定的 `FRIEND`（3）。App 继续批量取在线状态和拼装头像 |
| `POST /app/moments/friends` | `MomentFacade → MomentServiceImpl.friends → MomentViewSupport.pageFriends → UserMomentMapper.listFriends`。两次关注关联改为一次好友关联。按动态 `id DESC` 翻页，仍只返回 `COMPLETED`，排除缺失或已注销作者。组装时已知作者是好友，`followable=false`。图片、点赞、互动限制和作者展示规则沿用原逻辑 |
| `GET /app/user/following`、`/app/user/follower`、`/app/moments/following` | 继续按 `ACTIVE` 单向关注查询，互关者也在其中。B 取关 A 后，A 仍关注 B 时，A 能在关注动态看到 B，好友动态看不到 B |
| `GET /app/user/relation`、资料、批量关系和普通动态 | `UserBlacklistMapper.state`、`UserRelationService.relation/batchRelation` 和 `RelationListSupport` 仍按原方向判断无关系、已关注、被关注、好友及相应限制。只查好友表无法区分前面三种状态 |
| `POST /app/user/follow`、`POST /app/user/unfollow`、`POST /app/user/remove-follower` | `RelationWriter` 在原事务调用新增的 `FriendshipWriter`。幂等、权限、业务错误码、写接口返回和红点规则不变 |
| `POST /app/user/blacklist/add`、`/app/user/blacklist/remove` | `UserBlacklistServiceImpl.changeEdges` 在确认冻结或恢复的行数后按好友增减调用同一写入组件。黑名单事件、房间和 IM 同步流程不改 |
| `POST /app/auth/cancel` | `AccountCancellationService → UserRelationCleanupService.clear` 清除本人及反向好友记录。`UserStatisticsMapper.countRelations` 以账号为基表分别聚合关注、粉丝、好友，左连接补零，避免多表明细相乘 |
| 数量及定时校准 | `RelationStatsSupport` 通过 `UserFriendMapper.countByUserId` 计算好友数。`UserStatisticsMapper` 维持快照写入方式。App 的 `UserRelationRecalcScheduler` 每隔 10 分钟取 100 个账号，服务分批上限 200。**校准只修数量，无法修复错误的好友名单** |
| 数据对象与 Mapper | 新增 `UserFriendDO`，完整记录映射含 `id/created/modified`。新增 `FriendListRow` 承载本页必要资料和排序值并转换成 `RelationMember`。`UserFollowMapper` 移除旧的 `listFriend/countFriend`，保留关键词片段和方向查询 |
| 其他仓库 | `voice-app` 重新构建并发布依赖新 Core 的服务。Controller、Facade、DTO、Query、VO、客户端和 HTTP 文档契约无变化。`voice-common`、`voice-admin`、`voice-websocket` 无需改代码。后台上限配置、WebSocket 帧和消费者、Redis 键、任务调度配置均维持现状 |

名单关联 `user_account` 后在分页前过滤缺失或已注销账号。关键词沿用 `LOCATE` 在对方用户号或昵称中做字面包含匹配，`%` 和 `_` 不充当通配符。页大小默认 20、最大 50，多取一条判断下一页。名单非空页在 Core 的主查询及资料、关系组装从三次读库降为一次，红点读取和 App 端附加信息另计。好友动态省去一次批量关注关系查询，仍按页加载作者、图片和点赞状态。

相关契约见 [App 关系接口](../../voice-app/voice-app-web/docs/relation.md)、[动态接口](../../voice-app/voice-app-web/docs/moment.md)、[个人黑名单](../../voice-app/voice-app-web/docs/blacklist.md) 和 [Core 关系说明](relation.md)。

## 上线步骤

### 新库

由建库流程执行一次 [relation.sql](relation.sql)，同时准备账号表等原有依赖。空库无需回填。**该文件包含 DROP TABLE，存量环境禁止执行。** 启动服务不会自动迁移。

### 存量库

本次采用维护窗口内停写、回填、核对、整批切换。新版本直接读取好友表，旧版本不会同步维护它。混跑写实例会产生过期好友或缺行，并可能影响黑名单、名额和统计。

**首次迁移可直接执行 [migrate-user-friend.sql](migrate-user-friend.sql)。** 完成下方第 1 步的准备和第 3 步的停写后，选中已支持个人黑名单的 MySQL 8 业务库，在同一专用连接执行整个文件。脚本自带建表、来源检查、一次性回填和核对，无需传入用户号范围，也无需再运行分批重建脚本。重复执行只补缺行，不覆盖原记录。若来源异常，整次跳过插入。末尾结果中 `friend_rows` 为名单行数，每对好友两行，其余四项差异必须全为 0，确认副本追平后执行第 7 步。核对发生在提交后，出现差异时先按[修复与回滚](#修复与回滚)处理。

若数据量超过单次事务可承受的规模，或需要重建已有的错误记录，使用下方分批流程。

1. **准备和备份。** 核对业务库、UTC+3、MySQL 表结构与索引。`user_account.user_id` 和 `user_statistics.user_id` 必须各自唯一，`user_follow` 有 `uk_follower_following`、非空 `created` 和 `relation_status`。若还未接入个人黑名单，先按对应版本评估并执行一次 [user-blacklist.sql](user-blacklist.sql)，不要重复执行其中的 ALTER。确认历史用户号均为 8 位数字。备份关系与统计数据，记录旧应用制品、当前库版本和回退负责人。
2. **建表。** 在业务库执行 [upgrade-user-friend.sql](upgrade-user-friend.sql)。只新增表，可提前进行。已有同名表时 `IF NOT EXISTS` 不会纠正结构，须用 `SHOW CREATE TABLE user_friend` 和 `SHOW INDEX FROM user_friend` 与脚本核对。检查执行账号所需的建表、查询、插入和删除权限。应用运行账号无需建表权限。
3. **停写并排空在途事务。** 暂停所有实例的关注、取关、移除粉丝、拉黑、解除、注销和其他修改关系的脚本。暂停关系统计校准，最简单的方式是排空并停止承载这些入口和任务的 App 实例。禁止新读路径访问半成品。先在代表性数据上演练确定批大小、备份恢复时间和维护窗口。
4. **检查来源。** 按下面的用户号范围在同一连接运行 [check-user-friend.sql](check-user-friend.sql) 的范围回显与第一项差异查询。所有批次先查来源。自关注、账号缺失或注销、黑名单与冻结状态不符都应先核实来源，停止切换。首次回填前缺好友行属预期。
5. **逐批重建。** 每批设置上下界后执行 [rebuild-user-friend.sql](rebuild-user-friend.sql)。脚本在单个事务内按所属用户号删除旧名单、从两条有效关注生成新名单。反向关注允许跨批匹配。仅写 `user_friend`，不触发统计、流水、红点或出站消息。执行器必须遇错即停，失败立即在原连接 `ROLLBACK` 并重新处理该批，不允许客户端忽略异常继续 `COMMIT`。
6. **全量核对。** 全部范围回填结束后再按同样的范围逐批运行完整核对脚本。记录边界、耗时、差异和执行结果。任一批差异未处理、边界无效或漏批都不能切换。若有读副本，等副本追平建表和所有批次的提交。
7. **切换和观察。** 先安装 Common、Core，再打包 App。确认所有使用该链路的实例都加载新版本。恢复流量前验证互关、旧游标、好友动态、拉黑恢复、取关和注销。恢复写入和定时任务后，按业务用户抽查名单、快照和来源，观察失败率、锁等待、慢查询及复制延迟。发布过程不安排新旧双写实例同时工作。

### 批次与核对

以下为 MySQL 客户端示例，在 `voice-core/docs` 目录打开已选定业务库的专用连接。示例仅演示两个相邻区间，实际按数据密度拆分。`SOURCE` 是客户端命令，使用其他执行器时在同一连接按顺序执行文件内容。

```sql
SET time_zone = '+03:00';
SET NAMES utf8mb4 COLLATE utf8mb4_0900_ai_ci;
SET @first_user_id = '00000000';
SET @last_user_id = '00009999';
SELECT @first_user_id, @last_user_id;
SOURCE rebuild-user-friend.sql

SET @first_user_id = '00010000';
SET @last_user_id = '00019999';
SELECT @first_user_id, @last_user_id;
SOURCE rebuild-user-friend.sql

-- 继续覆盖全部剩余区间。所有批次提交后，再从首批开始逐段核对。
SET @first_user_id = '00000000';
SET @last_user_id = '00009999';
SOURCE check-user-friend.sql
```

两端都是含边界的 8 位字符串。每次重设两个变量并核实回显，首次升级须连续覆盖 `00000000` 到 `99999999`，不得把空参数造成的空结果当作通过。相同范围可以重跑，业务结果相同，物理主键和行时间可以变化。单批只覆盖本人方向，跨批好友在中途可能暂时只有一行。

| 核对脚本中的结果 | 通过条件 | 异常处理 |
|---|---|---|
| 范围回显 | 与本批计划完全相同 | 确认连接、变量类型、上下界和前导零 |
| 关注来源 | 无自关注、孤立账号、注销残留及冻结状态冲突 | 先查原始关注和黑名单，不凭好友表反推关注 |
| 从有效互关查好友 | 无缺行，时间、编号均匹配 | 排查漏批、旧实例写入和排序值 |
| 从好友反查 | 无多余记录、无缺反向记录 | 确认全部批次完成，核对两端 |
| 快照对照 | `friend_count` 等于本人名单行数，缺统计且无好友按零 | 名单正确后再校准统计，重新核对 |

四项差异查询分别最多返回 100 个样例。每一项都应返回零行，不能只对比总行数。修复后重复检查至无差异。

## 修复与回滚

**修复顺序为原始关注和黑名单、好友名单、统计快照。** 发现单边好友、拉黑后仍可见、建删好友影响行数异常或统计偏差时，先保留用户对、异常时间、版本和批次信息。核对所有写实例版本、是否存在绕过 Core 的脚本及原事务结果。不要从快照生成好友或用好友表反写原始关注。

- 只有统计错误时，确认好友名单和所有方向的原始关注正确，使用既有内部服务 `UserRelationService.recalculate(userId)` 在账号锁内重算三列。批量问题可通过 `recalculateBatch(afterId, limit)` 按账号主键分批处理。这里没有新增对外修复接口。
- 名单错误时，暂停相关读写和校准，按双方名单所属用户分别重建。单人修复时把两个边界设为同一 8 位号，受影响的其他方向也要覆盖。两边都修复后再查四项差异。不要在业务写入同时执行删除和回填。
- 若维护窗口内应用已停止且需修复少量统计差异，可在核准账号后用下面的 SQL 逐人处理。只对名单已核实的用户执行，避免把缺行错误写入统计。记录旧值，复查三项数量后再提交。

```sql
SET @repair_user_id = '00000001';
BEGIN;
SELECT user_id FROM user_account WHERE user_id = @repair_user_id FOR UPDATE;
SELECT * FROM user_statistics WHERE user_id = @repair_user_id;
INSERT INTO user_statistics (user_id, following_count, follower_count, friend_count, modified)
SELECT a.user_id,
       (SELECT COUNT(*) FROM user_follow WHERE follower_id = a.user_id AND relation_status = 'ACTIVE'),
       (SELECT COUNT(*) FROM user_follow WHERE following_id = a.user_id AND relation_status = 'ACTIVE'),
       (SELECT COUNT(*) FROM user_friend WHERE user_id = a.user_id),
       CURRENT_TIMESTAMP(3)
FROM user_account a WHERE a.user_id = @repair_user_id
ON DUPLICATE KEY UPDATE following_count = VALUES(following_count),
    follower_count = VALUES(follower_count), friend_count = VALUES(friend_count), modified = VALUES(modified);
SELECT * FROM user_statistics WHERE user_id = @repair_user_id;
-- 核对通过后在同一连接执行 COMMIT，失败或有疑问立即执行 ROLLBACK。
```

**切换前失败**可停止回填，回滚失败批次，继续运行已支持黑名单的旧制品。已提交的批次不会影响旧版本读取。**切换后回滚**先暂停关系写入和校准，排空新实例，整批退回支持相同黑名单语义的旧版本。保留新表，旧版本继续通过 `user_follow` 推导好友。核实关注和统计后恢复服务。不要用发布前备份覆盖切换后的有效用户操作。旧版恢复写入后，新表会逐渐过期，下一次发布前需重新全量回填与核对。

## 验收与性能验证

| 核心验证 | 对应用例或方式 |
|---|---|
| 无关注、单向、互关、两种解除方向、幂等、上限、账号资格、锁冲突 | `UserRelationServiceImplTest` |
| 并发互关、实际写入与完整 DO 映射、重新成为好友、出站失败和漏行回滚 | `FriendshipTransactionTest` |
| 同秒分页、旧游标、名单搜索、资料映射和红点 | `RelationListSearchTest` |
| 双方并发拉黑、部分解禁、原顺序恢复、超限恢复、单向关注、好友动态过滤和失败回滚 | `UserBlacklistServiceTest` |
| 好友动态本人点赞、隐藏关注按钮、无需重查关注 | `MomentViewSupportTest` |
| 活跃及冻结关系注销、不影响其他好友、批量重算、房间清理失败回滚 | `AccountCancellationServiceTest` |
| 脚本演练 | 在隔离库放入跨批互关、单向关注和双向冻结数据，重复回填同一批。注入缺行、错序、多余行、账号异常和计数偏差，确认各项差异可查出，修复后重新核对 |

本次在 H2 的 MySQL 兼容模式下，以 601 个测试账号和 2500 条动态对比改造前（`adb4e12`）与改造后的 Mapper SQL。数据包含单向关注、互关、冻结、已注销账号和同秒关注。24 组名单查询的用户号、顺序及游标值一致，5 组好友动态查询的动态编号及顺序一致。另行演练了分批重建、重复回填、异常核对和单人统计修复。

上线前还需在同版本 MySQL 预发库用脱敏数据演练，覆盖实际索引、锁竞争、事务回滚、时区和执行计划。分别选取无好友、普通好友数、接近上限和恢复后超限的用户，测首页、深页、关键词无命中、动态密集和动态稀疏场景。

```sql
-- 预发只读示例。用户号和游标替换成样本值，首页去掉两个游标条件。
EXPLAIN ANALYZE
SELECT f.sort_follow_id, a.user_id, a.nickname, a.avatar_key, f.friend_at
FROM user_friend f
JOIN user_account a ON a.user_id = f.friend_user_id AND a.status <> 'CANCELLED'
WHERE f.user_id = '00000001'
  AND (f.friend_at < '2026-12-31 12:00:00'
       OR (f.friend_at = '2026-12-31 12:00:00' AND f.sort_follow_id < 1000))
ORDER BY f.friend_at DESC, f.sort_follow_id DESC
LIMIT 21;

EXPLAIN ANALYZE
SELECT m.* FROM user_moment m
JOIN user_friend f ON f.friend_user_id = m.user_id
JOIN user_account a ON a.user_id = m.user_id AND a.status <> 'CANCELLED'
WHERE f.user_id = '00000001' AND m.status = 'COMPLETED' AND m.id < 100000
ORDER BY m.id DESC LIMIT 21;
```

对比旧版与新版的结果集、排序、游标、扫描行数、临时表与排序、接口 P95/P99，以及关系变更的事务耗时和死锁情况。重点检查本人名单是否利用分页索引、账号是否走唯一键、动态是否按用户对高效匹配。`LOCATE` 仍可能检查整份个人名单，多作者动态仍需按动态编号全局排序。本次没有引入全文索引或动态收件箱。
