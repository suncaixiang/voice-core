# Token 登录认证

APP 登录使用不透明的 Access Token 和 Refresh Token。Redis 里只保存 Token 的 SHA-256。原始 Token 只出现在登录和刷新的响应里。

管理端独立登录，使用 `auth:admin:` 前缀。管理端 Token 不能用于 App。房间会话也不能替代登录凭证。

上下文路径已经是 `/app`。接口路径不要再加一层 `/app`。

## 配置

配置在 `voice.security.token`，默认值写在 `voice-defaults.yml`。不要在代码里写死有效期。

| 配置 | 默认 | 含义 |
|---|---|---|
| access-token-ttl | 30m | Access Token 固定有效期，不滑动 |
| refresh-token-ttl | 30d | 与会话有效期保持一致，实际 TTL 跟 session-ttl |
| session-ttl | 30d | 登录会话有效期。从登录或最近一次实际续期开始计算 |
| access-token-grace-period | 120s | 刷新后旧 Access Token 的宽限期上限 |
| renewal-interval | 5m | 两次续期的最小间隔，设为 0s 可逐次续期 |
| refresh-replay-detection | true | 重试窗口结束后，旧 Refresh Token 再出现会注销整个会话 |
| redis-key-prefix | auth:app: | APP 会话前缀 |
| admin-redis-key-prefix | auth:admin: | 管理端独立前缀 |
| refresh-used-ttl | 24h | 已使用的 Refresh Token 标记能保留多久 |
| refresh-idempotency-ttl | 60s | 刷新响应丢失后，用同一个 Refresh Token 重试的窗口 |
| refresh-rate-limit | 30 | 同一个会话每分钟最多轮换多少次 |
| refresh-rate-window | 1m | 上面这个次数的统计窗口 |
| renewal-skip-paths | [] | 不续期的路径。`/room/heartbeat` 精确匹配，`/poll/*` 按前缀匹配 |

`voice.auth.jwt-secret` 不再签发 JWT。它只用来加密 60 秒刷新重试缓存。没配时，进程内会生成一把临时密钥，重启后这段缓存不能解密，客户端需要重新登录。

## Redis

所有键都带 `auth:app:`。值里没有原始 Token。

| Key | Value | TTL |
|---|---|---|
| auth:app:access:{sha256} | sessionId | Access Token 剩余时间，最长 30 分钟 |
| auth:app:refresh:{sha256} | sessionId | 与会话相同，有效业务请求后重置为 30 天 |
| auth:app:session:{sessionId} | Hash，见下表 | 与 Refresh Token 相同 |
| auth:app:user:{userId} | sessionId | 与会话相同。新登录覆盖旧会话。userId 为 8 位用户号 |
| auth:app:refresh-used:{sha256} | 时间、sessionId、加密后的刷新结果 | refresh-used-ttl |
| auth:app:revoked:{sha256} | 注销标记 | session-ttl。用来区分注销和自然过期 |
| auth:app:revoked-refresh:{sha256} | 注销标记 | session-ttl |
| auth:app:refresh-rate:{sessionId} | 刷新次数 | refresh-rate-window |

会话 Hash：

- sessionId、userId（8 位用户号）
- deviceId、appVersion、platform、language。这是辅助信息，不能单独当凭证
- currentAccessTokenHash、previousAccessTokenHash、currentRefreshTokenHash
- accessExpiresAt、previousAccessExpiresAt、sessionExpiresAt
- loginTime、lastActiveTime、lastRefreshTime、lastRenewalTime

一个会话最多同时有一个当前 Access Token、一个宽限期内的旧 Access Token、一个当前 Refresh Token。

## 登录

`POST /app/auth/login`

原来的账号字段保留。成功时增加：

```json
{
  "tokenType": "Bearer",
  "accessToken": "43位随机字符串",
  "refreshToken": "另一串43位随机字符串",
  "expiresIn": 1800,
  "refreshExpiresIn": 2592000,
  "expireAt": 1767484800000,
  "account": {}
}
```

`expiresIn` 是 Access Token 剩余秒数。`refreshExpiresIn` 是会话剩余秒数。`expireAt` 是会话到期的 Unix 毫秒。登录和刷新响应都带 `Cache-Control: no-store`。

第三方授权验证继续复用 `IdentityTokenManager`，年龄和注册名额规则不变。

### 三方登录记录

上线前在 voice 库执行 [user-login-record.sql](user-login-record.sql)。`POST /app/auth/guest/check` 仅根据 `X-Device-Id` 返回 `hasThirdPartyLogin`，由客户端决定是否展示游客入口。游客登录不查询或写入该表。

每次 Google、Facebook、Apple 登录成功（含首次注册登录）或游客转正成功，均在对应事务中向 `user_login_record` 追加一条记录。记录本次实际授权平台、用户号、设备号、客户端平台、App 版本、机型、系统版本、语言、登录 IP 和时间。机型与系统版本可为空。失败回滚，游客登录、刷新凭证和绑定平台均不新增记录。

设备号区分大小写。同一设备多次登录保留每次记录，按设备号查询时命中任一条即返回 `true`。退出、解绑或注销不清除历史。只记录上线后的授权，不从注册信息或临时会话回填。

### 第三方账号关联

存量库上线前执行一次 [upgrade-user-identity.sql](upgrade-user-identity.sql)，新库参考 [user-identity.sql](user-identity.sql)。正式用户每个平台最多有一条记录。保留 `uk_provider_subject` 防止跨账号占用，平台用户号按大小写精确匹配。`user_account.login_method` 只记录首次注册方式，不用于推断绑定状态。接口详见 [App 登录对接文档](../../voice-app/voice-app-web/docs/token-auth.md#第三方账号绑定与解绑)。

- 绑定只插入校验后的第三方身份。先检查全局归属，再检查本人是否已经使用该平台。唯一键冲突在事务回滚后复查，不能调用自动登录或转移原绑定。邮箱不作为归属依据。
- 绑定和解绑先锁本人账号，再复核账号状态及原登录会话。解绑时锁定当前全部绑定，只有仍绑定其他第三方平台时才允许删除目标平台。游客记录和同平台重复行不计为其他登录方式。重复解绑已解除的平台仍成功，注销在原清理事务中释放所有身份。
- 平台验证及头像转存均在事务外。正式登录在账号行锁内复核平台用户号、所属账号和已有的绑定编号，再签发新会话。若预读的绑定失效，拒绝该次登录。用户再次主动登录时按最新绑定处理。

### 游客权限与 IM 注册

`GUEST` 有独立账号和登录会话，可持业务凭证浏览和收听 RTC。正式账号专属操作按 `accountType` 判断。具体接口见[游客权限对接](../../voice-app/voice-app-web/docs/guest-permissions.md)。

游客通过 [POST /app/auth/upgrade](../../voice-app/voice-app-web/docs/guest-upgrade.md) 转正。验签、归属检查和名额预检完成后，按原注册设备取得游客锁，事务内锁定账号并复核登录。房间服务按用户号和登录编号同步清理待确认或已确认会话，再更新原账号、绑定平台和登记 IM 待办。转正不会重新签发凭证、刷新最近登录时间或清理全局在线连接。后续请求使用数据库中的新身份。

退房成功后若数据库事务失败，账号改动回滚，房间保持退出。旧游客的进房申请在落 Redis 前锁定同一账号并复核类型，迟到的确认不能恢复已清理的房间。只有正式账号注册或游客转正时写入 IM 待注册记录，转正时将原有的 `SKIPPED_GUEST` 恢复为 `PENDING`。签发 Chat 凭证先校验当前账号类型，私聊还要在补注册任一方之前校验双方均为正常正式账号。`profiles` 沿用原资料查询规则，不按类型筛选，也不触发注册。

补偿扫描 `user_im_account` 的 `PENDING`、`FAILED`、`DELETE_PENDING`。任务取得单用户 IM 锁后重读当前行。待注册或失败时通过 `UserAccountMapper.getByUserId` 读取业务账号，游客标记 `SKIPPED_GUEST`，已注销的正式账号转为待删除，其他正式账号继续注册。

正式账号注销时，事务内写入 `DELETE_PENDING`。提交后尝试强退并删除声网用户，删除成功或远端用户已不存在时清除本地 IM 行。远端不可用、未配置或抢锁失败时保留待办，交由同一补偿任务再次处理。游客注销不创建 IM 记录。

## 访问凭证

业务请求：

```http
Authorization: Bearer {accessToken}
X-Device-Id: ...
X-App-Version: ...
X-Platform: IOS
Accept-Language: ar
```

不要把 Token 放进 URL。Refresh Token 不要放进 Authorization。

校验顺序：公开接口直接放行；没有 Authorization 返回 40102；格式不对或 Redis 里对不上返回 40103；会话已被注销返回 40105。当前 Token 和宽限期内的旧 Token 都能通过，而且必须还能找到对应会话。

公开接口沿用原来的白名单：`/health`、`/auth/login`、`/auth/refresh`、`POST /auth/guest/check` 和文档路径。

## 滑动续期

Access Token 不续期。达到续期间隔的有效业务请求会把会话和当前 Refresh Token 一起重置为 `session-ttl`。刷新接口、登录接口，以及 `renewal-skip-paths` 里的路径不续期。

默认每 5 分钟最多续期一次，实际间隔不超过会话有效期的一半。间隔内请求仍校验登录及凭证有效期，跳过写操作。续期时一起更新 `lastActiveTime`、`lastRenewalTime` 和过期时间。配置为 `0s` 时，每次有效业务请求都续期。

距最后一次实际续期（或初次登录）满 30 天，会话和 Refresh Token 一起失效。没有累计登录上限。已经过期或注销的会话不会被续期重新建出来。

## 刷新

`POST /app/auth/refresh`

```json
{ "refreshToken": "..." }
```

不需要 Access Token。刷新保持原来的 sessionId，不重新登录，也不延长 30 天。

新 Access Token 取 30 分钟和会话剩余时间里更短的那个。新 Refresh Token 的有效期等于会话剩余时间。

同一次刷新在 Redis 脚本里完成这些事：写入新 Token、作废旧 Refresh Token、把旧 Access Token 放进宽限期、更新会话。旧 Refresh Token 不能再换出另一对 Token。

同一个会话一分钟内轮换超过 30 次，返回 42900。当前会话保持不变。

## 宽限期

刷新成功后，旧 Access Token 还能用一小段时间：

```text
剩余时间 = min(原来剩余时间, 120秒)
```

原来不足 120 秒就保持原来的剩余时间。已经过期的 Access Token 不会被重新激活。再次刷新时，更早的那个旧 Access Token 马上失效。

用旧 Access Token 做有效业务请求，可以续期会话和当前 Refresh Token，但不能延长这枚旧 Token 自己。

退出登录不受宽限期保护。当前 Token、旧 Access Token、Refresh Token 和会话一起删除。

## 响应丢失和重放

刷新已经成功，但响应没到客户端时，60 秒内用同一个旧 Refresh Token 再请求一次。如果该轮结果仍有效，服务端返回同一对凭证。

Lua 在同一次读取中返回当前刷新令牌哈希与有效期。Java 解密缓存后比对哈希。例如 R1 换到 R2，R2 又换到 R3，60 秒内迟到的 R1 重试返回 HTTP 409 和 `40906`，保留 R3。Redis 的幂等缓存格式保持不变。

这 60 秒的结果在 Redis 里是加密的，不是明文 Token。

超过 60 秒再拿这个旧 Refresh Token 来，视为重放。开启 `refresh-replay-detection` 时，整个登录会话会被注销，返回 40106。日志只记哈希前 8 位，不记原始 Token，也不记刷新请求体。

Key 自然过期后，没有标记就不再区分「没这个 Token」和「Token 过期了」。

## 退出

`POST /app/auth/logout` 需要 Access Token。`LoginSessions.revokeCurrent(userId, sessionId)` 只撤销本次认证的登录。匹配时撤销关联凭证，清理该登录的在房状态和实时连接。迟到的旧设备退出请求不影响新登录。账号保留，可以再次登录。

`POST /app/auth/cancel` 先撤销登录会话，随后在同一业务库事务内注销账号、释放绑定、[清理关注及好友关系](relation.md#注销账号)、[解散本人房间并移除管理员身份](room.md#账号注销)。提交后复核期间新签发的登录会话，迟到的登录若发现账号已注销，仅撤销本次会话。`LoginFilter` 发现账号被封禁时通知清理对应登录的房间会话并返回 `40301`。

## 错误码

| HTTP | 业务码 | 含义 | 客户端 |
|---|---|---|---|
| 401 | 40102 TOKEN_MISSING | 没带 Access Token | 去登录 |
| 401 | 40103 ACCESS_TOKEN_INVALID_OR_EXPIRED | Access Token 无效或过期 | 刷新一次 |
| 401 | 40104 REFRESH_TOKEN_INVALID_OR_EXPIRED | Refresh Token 无效或过期 | 清除登录态 |
| 401 | 40105 SESSION_REVOKED | 会话已注销 | 清除登录态 |
| 401 | 40106 REFRESH_TOKEN_REUSED | 刷新凭证已使用 | 清除登录态 |
| 409 | 40906 REFRESH_SUPERSEDED | 刷新结果已被更新 | 停止重试旧凭证，使用或等待最新凭证 |
| 403 | 40300 | 没有业务权限 | 不要刷新 |
| 403 | 40301 | 账号已封禁 | 不要刷新 |
| 429 | 42900 TOO_MANY_REQUESTS | 刷新太频繁 | 稍后重试，不要清除登录态 |
| 503 | 50300 AUTH_SERVICE_UNAVAILABLE | Redis 或认证不可用 | 不要清除登录态 |
| 503 | 50301 PRESENCE_UNAVAILABLE | 在线状态 Redis 不可用 | 不要把人标成离线，不要清除登录态 |

Redis 故障不会变成 401，也不会放行请求。

## 前端

1. 登录成功后保存两个 Token。iOS 用 Keychain，Android 用 Keystore。
2. 业务请求只在 `Authorization: Bearer {accessToken}` 里带 Access Token。
3. Refresh Token 只提交给 `POST /app/auth/refresh`。
4. Access Token 剩余不足 60 秒，并且马上有业务请求时，先刷新。不要在后台用定时器不停刷新。
5. 收到 40103 时调用刷新接口。原来的请求最多自动重试一次。
6. 同一个会话同一时间只允许一个刷新请求。其他请求等这次结果。宽限期内也可以继续用旧 Access Token。
7. 刷新成功后，仅当本地 Refresh Token 仍与请求一致时一起替换两个 Token。收到 40906 时保留最新凭证，停止重试旧凭证。
8. 登录接口和刷新接口不能再进入自动刷新。
9. 40104、40105、40106 清除登录态并回到登录页。
10. 网络失败、HTTP 503、42900 不清除登录态。
11. 业务错误和 403 不触发刷新。
12. 充值、扣款、送礼这类请求如果重试，沿用各自的幂等规则。认证层不会把它们变成可以随便重放的请求。

## 调用

登录成功后由 `LoginServiceImpl` 调用：

```java
loginSessions.issue(userId, clientStamp);
```

业务请求由 `LoginFilter` 调用：

```java
loginSessions.authenticate(accessToken, renew);
```

`renew` 为 true 时才滑动续期。

刷新：

```java
loginSessions.refresh(refreshToken);
```

退出登录使用 `loginSessions.revokeCurrent(userId, sessionId)`。注销账号使用 `loginSessions.revoke(userId)`。这里的 `sessionId` 为认证上下文中的登录编号，与客户端进房返回的房间会话编号不同。

Token 生成是 `LoginSessions.newToken`。Redis 使用 `LoginSessions.hash`。格式校验是 `LoginSessions.acceptable`。

## 已有 JWT

这次之前发出的 JWT 不会转成新 Token。用户需要重新登录。不要清理 Redis 里无关的键。
