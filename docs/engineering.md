# 研发规范

工作区根目录和 Common、Core、App、Admin 的 `.cursor/rules/00–08` 规则与五个仓库的本文同步维护。WebSocket 单独开发时以本文为准。

## 项目

工作区根目录不是 Git 仓库。五个仓库各自独立：

| 仓库 | 职责 |
|---|---|
| voice-common | 公共技术组件。不依赖 Core、App、Admin、WebSocket |
| voice-core | 公共业务。不依赖 App、Admin、WebSocket |
| voice-app | 客户端。8080，上下文 `/app` |
| voice-admin | 运营后台。8081，上下文 `/admin` |
| voice-websocket | 长连接。8082，上下文 `/ws` |

Spring Boot 3.5.16，Java 21。`groupId` 和包名保持 `com.voice`。不引入 Spring Cloud、Nacos、Gateway、Feign、Dubbo、Spring Security。

业务时间用 GMT+3，与现有 SQL 注释里的 UTC+3 是同一时区。不改成 UTC。

没有明确要求时，不调整模块边界、依赖方向和已有业务语义。

本机 PATH 默认的 `java` / `mvn` 是 Java 11 与 Maven 3.5.0，不能直接用来编译本项目（`maven-enforcer-plugin:3.5.0` 要求 Maven ≥ 3.6.3）。打包、安装和测试前必须切换到与 IDEA 相同的工具链：

```bash
export JAVA_HOME="$HOME/.local/jdks/jdk-21/Contents/Home"
export PATH="$JAVA_HOME/bin:$HOME/.local/maven/apache-maven-3.9.11/bin:$PATH"
```

约定（命令行与 IDEA 一致，禁止混用另一套）：

| 项 | 路径 |
|---|---|
| Maven home | `$HOME/.local/maven/apache-maven-3.9.11` |
| User settings | `$HOME/.local/maven/apache-maven-3.9.11/conf/settings.xml` |
| Local repository | `$HOME/.m2/repository` |
| JDK | `$HOME/.local/jdks/jdk-21`（IDEA 可用 temurin-21，同源 JDK 21） |

不要使用 `/Users/suncaixiang/Documents/Tools/apache-maven-3.5.0`，也不要把本地仓库指到 `$HOME/Repository`。共享 BOM（如 `voice-common-bom`）只装在 `~/.m2/repository`；另一仓库缺包或缓存了失败记录会导致依赖解析失败。

`voice-common` 或 `voice-core` 有改动时，先在各自目录执行 `mvn -B install -DskipTests`，再构建依赖它们的服务。

口令、Token 和密钥不写入代码、仓库和命令输出。

## Java 注释

类、接口、枚举、业务字段、业务方法使用中文 JavaDoc，说明职责或含义。

业务方法体内，分支、校验、锁、写库、对调参数等步骤用中文行内注释说明为什么。不要只在方法上写 JavaDoc，方法里面也得有注释。禁止空注释、复述方法名或把下一行代码再说一遍。

可以不写 JavaDoc 的只有：Getter、Setter，以及方法名已经说明行为的 `@Override`。Lombok 生成的访问器不手写注释。方法体仍要按上面写步骤注释。

新增类、接口、枚举、record、注解类型及测试类的 JavaDoc 先写中文职责，空一行后写 `@author scx`。禁止空注释、复述方法名，以及把字段类型再写一遍。

```java
/**
 * 用户账号。
 *
 * @author scx
 */
public class UserAccountDO {
    /** 已公开的头像对象键。审核中的新图不写这里。 */
    private String avatarKey;

    /**
     * 按主键取仍可使用的账号。已注销时返回空。
     */
    public UserAccountDO getActive(long id) {
        // 注销账号仍占主键，这里不当可用。
        return mapper.getActive(id);
    }
}
```

## 分层

客户端现有路径是 Controller → Facade → Core Service。Controller 只做入参校验、OpenAPI 和 `ApiResponse`。Facade 把 Request 转成 Core 的 Command，再把 Core 结果转成 Response。业务规则留在 Core Service。

后台的账号、角色、菜单、日志留在 `voice-admin`。这些 Controller 调用本仓库的 Service，不放进 Core。用户、配置、图片等公共规则只在 Core 实现。App 和 Admin 调用 Core，不各写一套。

Mapper 由 Service 直接使用。不为了分层再包空的 Repository。数据库实体放在 `dataobject`，不改名。

Core 的入参是 Command、查询对象或基础类型，出参是领域对象或结果对象。Core 不依赖 `com.voice.app` 和 `com.voice.admin`，不引用它们的 Request、Response、DTO、VO，也不返回 `ApiResponse`。

Common 不依赖 Core、App、Admin、WebSocket。App 与 Admin 互不依赖。WebSocket 依赖 Core，不依赖 App、Admin。协议对象留在 `voice-websocket`。新增公共业务时，规则进对应的 Core Service；没有这个模块时再新建，不先建空模块。Request 和 Response 留在 `voice-app-base` 或 `voice-admin-base`。

### 职责划分与代码简化

- 职责清晰、可读性和可维护性优先于消除重复。先明确每个方法负责什么，再提取语义相同、变化原因一致的步骤。允许不同入口保留少量相似代码。
- 入口特有的规则由各入口处理。App 的 Controller 校验请求格式，Facade 的公开方法绑定身份、检查入口权限和允许的业务场景。共享业务规则由 Core Service 实现，Mapper 负责数据读写。
- 禁止为了合并调用入口而给公共方法增加 `boolean` 开关。两个入口允许的问题类型不同时，各自在公开方法校验，只把已确认的类型和身份传给共用的提交方法。
- 私有方法可依赖所有调用方已经保证的条件，避免重复判空和重复校验。Core 仍须保证业务不变量。权限、归属或状态可能并发变化时，在事务、行锁或原子更新中复核。
- 严格区分可选与禁止。免登录接口允许携带有效凭证，字段可为空也允许传入有效值。额外限制必须有明确的需求或既有契约依据。
- 简单需求优先采用直接实现。不得为假设的未来需求新增业务限制、数据库字段、配置项或抽象层。

### 业务枚举与协议值

- 取值固定的业务类型、状态、操作、事件和可变更字段使用枚举。按业务含义分别定义，已有合适的枚举直接复用。Java 内部用枚举传参和判断，禁止散写业务编码字符串。
- 在数据库、Redis、JSON 和第三方接口边界按既有编码转换，保留对历史数据及未知值的处理。枚举分发优先用穷尽式 `switch` 表达式，让编译器检查遗漏的分支。
- Java 已确定的事件名通过参数传给 Lua。脚本内部决定的事件集中定义在共用片段，用测试核对实际报文与 Java 枚举。新增事件或公开字段时补充协议兼容性和禁止公开字段的回归断言。

### 对象转换与重复代码

- DTO、Query、VO 等需要作为复制源的普通 Java Bean 优先继承 `AbstractObject`。只作为目标时无需继承。保留有不可变约束的 record 和已有父类，避免为省几行赋值改变接口契约、序列化或相等性。
- 同名、同类型且含义一致的属性优先用 `source.clone(Target.class)`。目标需要可访问的无参构造与 setter，源需要标准 getter。已有父类时可用 `BeanCopierUtils.copyProperties(source, target)`。复制是浅拷贝，类型不兼容可能静默跳过。不要将普通 record 访问器当作 JavaBean getter。
- 批量转换优先用 `ObjectUtils.convertList`，仅在空输入返回空列表、跳过 null 元素符合契约时使用。需过滤、合并、重排或逐项转换时保留显式逻辑。
- 只复制允许透传的字段。登录身份、房间会话、权限、审核状态和后台标志由服务端决定。App 从登录上下文取得房主，调用 `create(command)`，按该房主是否创建过房间判断。运营代建经授权后从后台上下文取得操作人，调用 `createByAdmin(command, adminId)`，按房主当前是否仍有有效房间判断。各入口分别处理身份、资格和日志，落库时只共享已确认的数据。敏感输出、局部更新、异名或类型转换优先显式映射，避免泄露字段或覆盖已有值。
- 必填请求已在入口校验且调用链保证非空时，避免每个字段重复判空。可选请求、更新时未传字段和默认值保留原语义。转换测试覆盖字段值、父类分页参数、空值和受保护字段，防止新增同名属性改变权限。
- 注释重点说明手动覆盖字段、保留空值、鉴权复核、事务边界及失败兜底的原因。检查类型、业务字段和方法的中文 JavaDoc、类型的 `@author scx` 及关键分支的中文行注释。

## 数据库

表和字段都写中文 `COMMENT`。字符集用 `utf8mb4`。建表和改表放在仓库 `docs/` 的 SQL 里，手工在 voice 库执行。启动时不跑迁移。

`UPDATE` 和 `DELETE` 必须带条件，按主键或明确的业务键限定范围。禁止无 `WHERE` 的更新和删除，也禁止 MyBatis-Plus 用空 Wrapper 更新或删除。

```sql
DELETE FROM sensitive_word WHERE id = #{id}
```

```java
accounts.update(user, Wrappers.<UserAccountDO>lambdaUpdate().eq(UserAccountDO::getId, id));
```

图片字段保存对象键，例如 `avatar_key`、`background_key`、`object_key`。不把 CloudFront 地址写入数据库。公开地址用现有的 `MediaStorageService.publicUrl`（实现是 `S3MediaStorageService`）现算。不另做 `MediaUrlService`。

时间字段的业务时区是 GMT+3。COMMENT 里标明含义。不把业务时间改成 UTC。

房间业务关联使用 `room_no CHAR(7)`，保留前导零。内部自增主键可用于存储和分页。

所有新表必须包含主键 `id`、创建时间 `created` 和更新时间 `modified`，单行配置表也必须包含这三列。由数据库自动维护两个时间字段。建表时同步核对实体和 Mapper 的完整记录查询，确保三列都能读出。

普通表使用自增主键时按以下示例定义。单行配置表可使用固定主键，例如 `room_setting` 固定 `id = 1`。

```sql
id       BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键',
created  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，UTC+3',
modified DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间，UTC+3',
PRIMARY KEY (id)
```

## 接口

统一返回 `ApiResponse`：`code`、`message`、`data`、`requestId`。成功时 `code` 为 0，用 `ApiResponse.ok(data, RequestIds.current())`。失败用 `BizException` 和 `ErrorCode`，由全局异常转成 `ApiResponse.fail`。

客户端上下文是 `/app`，端口 8080。后台上下文是 `/admin`，端口 8081。方法上的路径不要再加一层上下文。

不要共用一个接口路径。一条路径只做一件事，不要同一 URL 用 GET 和 POST 区分查询和写入。写操作在路径里带动作，例如 `/like`、`/unlike`、`/delete`、`/create`、`/update`。

后续新增接口一律用 POST，不要用 GET。查询条件放请求体，用一个实体类（`@Valid @RequestBody`），不要拆成 `@RequestParam` 和 `@ParameterObject`。没有入参也可以 POST。已有 GET 不要顺手改，除非明确要求。

Request、Query 放在各服务 base 模块的 `model.request`。Response 放在 `model.response`。Core 使用 Command 和结果对象。Controller 不把 `dataobject` 直接返回给调用方。

Controller 保留 `@Valid`、`@Tag`、`@Operation`。业务分支放在 Core Service。凭证不放进 URL。Refresh Token 只出现在刷新接口的请求体。登录和刷新响应设置 `Cache-Control: no-store`。

App 列表按 `voice-app-web/docs/cursor-page.md` 使用游标。请求传 `cursor` 和 `size`，默认 20、最大 50。响应使用 `items` 和 `nextCursor`。后台仍用页码分页。接口变更时同步更新对接文档。

房间内操作加 `@RequireRoomSession`。例如房主专属接口用 `@RequireRoomSession(roles = RoomRole.OWNER)`。由服务端获取身份，保留房间号入参时用 `RoomContext.require(roomNo)` 防止跨房操作。房间会话使用 `X-Room-Session-Id` 请求头。申请、确认、退出、查询当前房间和续签按 `voice-app-web/docs/room-members.md` 处理。

### 写入与查询分离

- 写接口只做必要的业务校验、写入和关联数据同步。禁止为响应回查详情、统计、在线状态、红点或展示配置。展示数据由独立查询接口提供。
- 修改、删除、状态变更默认返回 `ApiResponse<Void>`，成功时 `code = 0`，`data` 为空。新增操作默认也只返回成功，后续操作确实需要标识时仅返回必要的业务编号，例如建房返回 `data.roomNo`。
- 上传、登录、刷新凭证、申请或确认会话等操作可返回后续流程必需的对象键、凭证和状态。保留未明确调整的既有接口契约。
- 响应变更需同步更新对接文档，测试断言返回字段和必要的事务行为，检查写入后没有多余的展示查询。

## 安全

不引入 Spring Security。认证继续用现有 Access Token 和 Refresh Token。

客户端由 `LoginFilter` 校验。公开接口只有现有白名单：`/health`、`/countries`、`/banners`、`/auth/login`、`/auth/refresh`、`/moments/square`、`/moments/{id}/comments`、`/user/account/{userId}` 和文档路径。其他接口只认 `Authorization: Bearer {accessToken}`，不读 URL 参数。广场、评论列表和别人主页头带了凭证时仍会校验。

游客 `GUEST` 已登录。App 仅在正式账号专属操作标注 `@RequireRegularAccount`，复用 `LoginContext` 中的账号。房间内操作沿用 `@RequireRoomSession(allowGuest = false)`。Core 独立校验业务目标的资格，资料查询不套用互动权限。

后台由 `AdminAuthFilter` 校验 Token。需要授权的方法加上 `@RequirePermission("模块:资源:动作")`。写操作再加上 `@AdminOperation`。权限标识沿用已有的 `system:`、`config:` 前缀，不另起一套注解。

Redis 里只存 Token 的 SHA-256。原始 Token 只出现在登录和刷新的响应里。日志、异常和操作记录不写口令、原始 Token、刷新请求体。需要对照时只记哈希前 8 位。

客户端会话前缀是 `auth:app:`。后台前缀是 `auth:admin:`。两边不能混用。密钥放在配置里，不写进代码。

## Redis

连接统一使用 Common 的 `RedissonClient` 和 `StringCodec`，配置沿用 `spring.data.redis`。缓存使用 `RBucket`，集合使用 `RMap`、`RSet` 或 `RScoredSortedSet`，消息通过 `RTopic` 发布和订阅。业务键放在所属模块，并带稳定前缀。客户端会话用 `auth:app:`，后台会话用 `auth:admin:`。在线状态用 `{presence}:`。配置缓存沿用现有键，例如 `user:sensitive-words`。

在线索引批量查分和房间头像预览使用 `ZMSCORE`，Redis 版本需为 6.2 或更高。全站在线人数、分页和批量判断通过 Redisson 按 Redis 服务端时间读取。最近上线列表先按序号取候选，再用 Redisson 原子批次复核序号和心跳截止时间，过期或已重连的位置只推进游标。

可从数据源恢复的普通对象缓存使用 Common 的 `RedisObjectCache.getOrLoad`。单个对象传 `Class<T>`，列表传保留元素类型的 `TypeReference<List<T>>`。按完整类型复用 `TypedJsonJacksonCodec`，直接读写 `RBucket<T>`，业务层不手动转换 JSON。空列表属于命中，格式损坏时回源，Redis 连接或超时异常向上抛出。调用 `clear` 在事务提交后切换版本。

业务脚本按操作拆分，每个执行入口在所属模块的 `src/main/resources/lua/<业务目录>/` 下使用独立的 `.lua` 文件。Java 通过 `RedisScripts.load` 在类初始化时加载，不内嵌 Lua。普通查询优先使用 Redisson，固定命令需要同一快照时使用原子批次。仅将多个入口共用且有独立职责的逻辑放到同目录的 `shared/`，入口用独占一行的 `-- @include shared/名称.lua` 引入。仅支持一层引用，不在脚本中按操作名分发业务。

Lua 参数和频道默认沿用 `StringCodec`。Lua 同时返回状态码和 JSON 时，先按协议处理 `busy`、`invalid` 等状态码。房间会话和名单通过 `JsonUtils.readRequired` 解析，失败不能当作未进房或空名单。允许丢弃的消息使用 `JsonUtils.readOrNull`，生成 JSON 文本用 `JsonUtils.write`。沿用应用注入的 `ObjectMapper`，异常和日志不得包含原始报文。

删除必须指向已知的完整键，和现有缓存、会话一样调用 `redis.getKeys().delete(key)`。需要删多条时，先按代码里已经拼出的键逐个删除。

跨步骤互斥用 `RLock`，按业务键限定范围，在 finally 中仅由持锁线程释放，禁止手动删除锁键。多键原子操作使用 Common 的 `RedisScripts` 调用 `RScript`，脚本放业务模块，明确 KEYS、ARGV 和返回类型，不重复加锁。

禁止 `KEYS`、`FLUSHDB`、`FLUSHALL`。生产代码不用 `SCAN` 扫全库。值里不放原始 Token 和口令。

不要清理与本次操作无关的键。过期靠 TTL，不靠清空实例。

房间成员沿用 `{rooms}:` 前缀。并发修改在线状态时在 Lua 中核对当前会话并原子更新相关索引。涉及数据库权限变更时，在事务内重新核验操作人和业务条件，覆盖旧会话迟到、重复请求和切房场景。

## 测试

测试放在对应模块的 `src/test/java`，包名与被测类一致。类名以 `Test` 结尾。

改动行为时，补或修改能失败的断言。只改注释时，不改断言的含义。

Redis 测试只删除本次写入的键。清理可以使用 `SCAN`，生产代码不可以。

说明测试结果时，只写实际执行过的命令和结果。没跑的测试不要写成通过。

## 开发

### 开发前检查

改代码前先搜索已有类、方法和 SQL。能沿用 `MediaStorageService.publicUrl`、`LoginSessions`、`RequirePermission` 这类实现时，不平行再写一套。

- 对照需求、现有接口和测试，确认本次要改变的行为及必须保持的契约。
- 从各入口跟到最终读写操作，明确身份来源、校验位置、事务边界和各层职责。分清入口差异与真正共用的步骤。
- 逐项检查新增方法、参数、字段和配置的必要性。简单改动直接完成这些检查，无需单独提交设计方案。

### 交付前自检

沿本次改动涉及的调用链逐项检查，发现问题先简化，再运行相关测试和质量检查。

- 每个方法的职责是否清晰？公共方法是否为了复用而根据调用入口分支？
- 同一条件是否被重复校验？简化后是否仍保留必要的权限、业务和并发校验？
- 能否删去多余的参数、私有方法、透传层或条件分支，让调用关系更直接？
- 是否增加了需求和契约没有要求的限制？各入口应允许和应拒绝的情况是否都有回归断言？

### 交付验证

1. 检查中文 JavaDoc、新增类型的 `@author scx` 和方法内关键步骤注释。
2. 运行与改动对应的测试。`voice-common` 或 `voice-core` 改过并要被其他仓库使用时，先 `mvn -B install -DskipTests`。
3. 仓库里已经配置的质量检查一并运行，例如 `mvn -B verify`。检查 Checkstyle、PMD、CPD、SpotBugs 和已有架构测试。不得为通过检查而放宽规则或扩大存量豁免。

没有实际执行的测试或检查，不得在说明里写成通过。命令输出里的口令、Token 不要复述。

没有明确要求时，不调整架构、不合并公共实现、不改 SQL 和事务、不改业务语义。

## 实现复用与并发约定

跨事务外部调用先持久化待办，再由执行器领取。远端调用不持有业务行锁，写回时在独立事务内重新读取最新状态并校验领取编号。人工操作与异步任务共用同一行锁和明确的状态转换。审核场景由 ImageScene 注册，未知场景禁止走默认换图逻辑。新增场景需验证人工先完成、旧租约迟到和重复提交。

国家、Banner、用户设置和敏感词共用 `RedisObjectCache`。业务层只负责键、类型、回源和业务校验。用户设置缺失时仍返回业务错误。缓存读取与回填固定使用同一版本，旧查询的迟到写入由 `voice.cache.ttl` 回收。RedisBatch.scan 用于 IM 补注册和关注计数校准，voice.jobs.prefix 默认 voice，共享 Redis 的不同环境请显式区分。

房间会话恢复和身份校验通过 Redisson 原子批次读取。进房、确认、切房等条件写入仍由 Lua 原子执行。缓存未就绪时在行锁内回填，最多重试一次。保留数据库有效状态校验，管理员写入在行锁内复核原会话。

`MediaReviewServiceImpl` 负责建单、查询和人工批量事务。业务只调用 `runMachine`，由 `MediaReviewCoordinator` 统一登记提交回调、领取任务和写回结论。`MediaReviewRetryScheduler` 由 App 显式导入，禁止在共享模块自动扫描启动。`MediaReviewHandlers` 按 `ImageScene` 提供 `MediaReviewHandler`，新增需审场景必须有且只有一个处理器。处理器先更新资源，再在同一事务内更新关联业务。

`BizOutboxRetryScheduler` 仅由 WebSocket 入口显式导入，禁止通过 `@Component` 在共享 Core 中自动注册。业务事务提交后按用户将本次出站消息放入有界队列，批量扫描仅用于补偿。即时投递和补偿共用数据库条件领取。IM 注册和房间分批回收分别使用独立执行器。禁止提交线程等待需要新连接的任务，队列饱和时由原有数据库待办继续补偿。

账号写入按本次业务指定字段，更新时间由数据库维护。换图与审核回写共用账号行锁。状态迁移复核当前资格。注册名额在设备、IP 两把分布式锁保护下重新统计，获取锁时不持有数据库连接。评论和回复增删先取得动态写锁，再依次锁定涉及的一级评论和实际目标。每条未删除评论或回复计一次，级联删除按实际删除的总行数扣减。人工审核先按审核单主键升序锁齐整批，再按关联对象顺序应用结果。

`RoomAccessPolicy` 统一判定房间有效性、账号状态、原房间匹配、房主和任命资格。`RoomMemberSnapshot` 统一在缓存未就绪时锁房、回填并重试一次。管理员变更仍在业务事务内复验原会话。用户号、房间号以及经审核允许展示的资源键须以校验结果覆盖浅复制值。

## 第二阶段并发约定

出站消息逐条保留事件编号。同一账号每组最多三条，工作线程按主键组合领取，部分领取时只处理本令牌持有的行。成功批量回写，失败逐条退避。机审按本机剩余容量扫描，相同审核单在单实例只排队一次，跨实例仍通过数据库领取。

`FixedDelayJobs` 由 App 和 WS 显式导入，工作结束或入队被拒绝后重新计时。IM 补注册只在游标锁内投递工作，注册在工作线程持账号锁执行。关系校准和 GeoIP 更新仅 App 启动。房间资料全量保存共用一份词表，锁前准备文本，锁内复核角色、历史短名和封面。运营配置写入在用户库事务中返回锁内变更快照，不回查展示数据。

## 批量读取与房间通知

房间通知类型使用 `RoomEventType`，操作日志分类使用 `RoomOperationType`。资料变更用 `RoomInfoField` 限定可公开的字段，入库时保留原有逗号分隔的字段名。换封面时仅在审计差异中保存 `coverKey`，投递时按当前审核结果计算 `coverUrl`。清空资料保留显式的 JSON 空值。

登录快照仅限本次请求展示。动态查询使用服务端传入的查看者状态，评论者和被回复者合批查人。多图发布按场景和键预查资源，再批量查绑定，按资源 ID 升序条件占用，按提交顺序保存展示位置。注册和新增关注消耗名额时在原互斥范围内读库。

房间名单批量查房主和管理员的加入分数，窗口起点为零时跳过排名。旧游标使用成员版本复核。角色实际变更时同时清除管理员集合、推进成员版本，回填和广播不重复推进。黑名单的同房冷读仅共享完成信号，权限结果按用户独立检查。

房间资料和管理员变更随写事务登记到 `room_event_task`。即时与补偿共用 15 秒领取租约，按任务主键和本轮截止时间完成。未知类型保留并告警。拉黑立即按原会话清理，旧任务仍兼容 `former_admin`。部署时协调切换所有房间写入节点和 App 补偿节点，旧消费者不能读取新角色任务。
