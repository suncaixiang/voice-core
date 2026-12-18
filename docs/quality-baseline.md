# 质量基线

2026-12-08。本文件只记录现状。重复实现、超长方法、架构和并发问题没有改。

本地命令使用 JDK 21.0.13.1 与 Maven 3.9.11。`mvn -B verify` 通过。测试失败均为 0：

| 模块 | 测试 |
|---|---|
| voice-core-config | 2，含 `CoreArchitectureTest` |
| voice-core-infrastructure | 20，含 `CoreArchitectureTest` |
| voice-core-user | 34，含 `CoreArchitectureTest` |

## 门禁

`verify` 上挂着 Checkstyle 10.21.4、PMD 7.7.0（含 CPD，最少 100 个 token）、SpotBugs 4.9.3。属性 `quality.enforce` 默认为 `true`。

存量违规按下面的粒度写入基线，规则本身开着。新文件没有对应条目。

| 工具 | 基线粒度 | 本仓库条目 |
|---|---|---|
| Checkstyle | 文件 + 检查 | 45 |
| PMD | 全类名 + 规则 | 24 个类，58 条违规 |
| CPD | 一组重复文件 | 0。100 token 下没有重复 |
| SpotBugs | 类 + 缺陷模式 | 7 个类，10 条缺陷 |

引入基线前，Checkstyle 120 条：`JavadocVariable` 100，`MissingJavadocMethod` 11，`ConstantName` 8，`JavadocStyle` 1。SpotBugs 10 条：`EI_EXPOSE_REP2` 5，`EI_EXPOSE_REP` 2，`EQ_OVERRIDING_EQUALS_NOT_SYMMETRIC` 2，`HSC_HUGE_SHARED_STRING_CONSTANT` 1。

旧文件上同一检查或同一规则的新增违规仍被豁免。

Checkstyle 10.21.4 的 `JavadocVariable` 不接受记录组件这个 token，记录组件的字段注释没有被这条规则检查。

SpotBugs 4.9 的 `Annotation` 过滤只认类上的注解。Lombok 把 `lombok.Generated` 标在方法上，所以 `EI_EXPOSE_REP`、`EI_EXPOSE_REP2` 按 `get`/`set`/`is` 方法名排除。手写的同名访问器也不会被这两条规则拦住。

ArchUnit 只断言两件事，三条测试都通过：`com.voice` 主代码不依赖 `com.voice.app`、`com.voice.admin`。本仓库没有对外 Controller。

## 重复实现

CPD（100 token）为 0。按去掉空行和注释后的 12 行窗口扫描四个仓库的主源码，和本仓库相交的重复窗口是 0。

SpotBugs 报告 `LoginSessionScripts.REFRESH` 约 5912 个字符，并出现在另外 2 个 class 文件里。源码常量仍是一处，没有拆，也没有改脚本。

## 超长方法与复杂度

PMD 的 `NcssCount`（方法默认阈值 100）没有违规。按花括号扫描、签名行带访问修饰符的方法里，达到 40 行的只有 `ImageTypes.contentType`，61 行。

超过 PMD 默认阈值、已进基线、本次不改的复杂度：

| 位置 | 规则 | 报告值 |
|---|---|---|
| `LoginSessions` 类 | 圈复杂度 | 合计 107，最高 15 |
| `LoginSessions.fromRefresh` | 圈复杂度 | 15 |
| `LoginSessions.authenticate` | 圈复杂度 | 12 |
| `LoginSessions.decrypt` | 圈复杂度 | 11 |
| `OrdinaryUserIds.matches` | 圈复杂度 / 认知复杂度 / NPath | 16 / 20 / 1154 |
| `IdentityTokenManager.verify`、`facebook` | 圈复杂度 | 14 |
| `IdentityTokenManager.dev` | 圈复杂度 | 11 |
| `MediaReviewServiceImpl.decide` | 圈复杂度 | 13 |
| `LoginServiceImpl.login` | 圈复杂度 / NPath | 10 / 256 |
| `CountryLookup.lookup` | 圈复杂度 | 11 |
| `AliyunContentSecurityService` 两处方法 | 圈复杂度，其中一处还有认知复杂度和 NPath | 超过默认阈值 |
| `ImageTypes` 两处方法 | 圈复杂度，其中一处还有认知复杂度和 NPath | 超过默认阈值 |
| `PublicHttps.parse`、`forbidden` | 圈复杂度 | 超过默认阈值 |
| `CountryServiceImpl` | 圈复杂度 | 超过默认阈值 |

`SensitiveWordServiceImpl`、`IdentityTokenManager`、`LoginSessions`、`AccountServiceImpl`、`LoginServiceImpl`、`ImageScene`、`S3ObjectStore`、`Ages` 共 13 处新异常没有带上原异常栈（`PreserveStackTrace`）。

## 架构

ArchUnit 通过：配置、基础设施、用户三个模块的主代码不引用 App 或 Admin。

仍留在基线里、本次不改的结构问题：

- `CountryQuery`、`SensitiveWordQuery` 覆盖了 `PageParam` 的 `equals`，SpotBugs 认为可能不对称。
- `LoginResultBO`、`ProfileResultBO` 的构造把外部可变对象存进字段，访问器再把同一引用交出去。
- `AliyunContentSecurityService`、`S3MediaStorageService` 的构造同样保存外部可变对象。
- `AliyunContentSecurityService` 有一处空 Javadoc，Checkstyle 已按文件豁免。

## 并发

- `LoginSessions` 有两处 `volatile`：`clock` 和测试用的 `prefixOverride`。PMD 报了 `AvoidUsingVolatile`。会话脚本仍通过 Redis 执行，没有改锁或脚本。
- `PublicHttps.read` 在 `HttpClient.send` 被中断时恢复中断标记并抛出 `IOException`。PMD 把这里记为 `DoNotUseThreads`。没有新增线程。
- `AliyunContentSecurityService` 一处普通 `HashMap`，PMD 报了 `UseConcurrentHashMap`。
- `MediaStorageConfiguration` 两处资源关闭，PMD 报了 `CloseResource`。
- 基线里没有 Redis `KEYS`、`FLUSHDB`、`FLUSHALL`。`LoginSessionScripts` 里的 `KEYS[1]` 是 Lua 的键数组。

## 未解决

- 上表里的复杂度、异常栈、`equals`、可变对象暴露、`volatile` 和资源关闭都还在，只是不再让 `verify` 失败。
- 业务方法的中文注释没有补全。本批只补了实体、请求、响应、命令、枚举，以及原先只有 `@author` 的类型职责。
- 记录组件字段注释不在 Checkstyle 的检查范围内。
- `LoginSessionScripts` 的长脚本常量没有拆。
- 没有把上传、审核、登录里相似的步骤抽成公共实现。
