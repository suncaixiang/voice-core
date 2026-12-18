package com.voice.user.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.JsonUtils;
import com.voice.user.dto.PlatformIdentityDTO;
import com.voice.infrastructure.config.VoiceProperties;
import com.voice.user.enums.LoginMethod;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 校验 Facebook、Google、Apple 的身份令牌。不信任客户端自己报的用户号。
 *
 * @author scx
 */
@Component
public class IdentityTokenManager {
    private static final String GOOGLE_KEYS = "https://www.googleapis.com/oauth2/v3/certs";
    private static final String APPLE_KEYS = "https://appleid.apple.com/auth/keys";
    private static final String FACEBOOK_KEYS = "https://www.facebook.com/.well-known/oauth/openid/jwks/";
    @Resource
    private VoiceProperties properties;
    /** 沿用应用的 JSON 配置，平台响应只在校验身份时解析。 */
    @Resource
    private ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    /**
     * 每个平台一份公钥源。Nimbus 自己缓存公钥并提前刷新。
     */
    private final ConcurrentHashMap<String, JWKSource<SecurityContext>> jwkSources = new ConcurrentHashMap<>();

    public PlatformIdentityDTO verify(LoginMethod method, String token) {
        PlatformIdentityDTO dev = dev(method, token);
        // 开发适配器命中就不再打平台，避免本地令牌被当成正式 JWT。
        if (dev != null) {
            return dev;
        }
        // 空令牌无法验签，按登录失败而不是参数格式错误。
        if (token == null || token.isBlank()) {
            throw new BizException(ErrorCode.AUTH_FAILED);
        }
        try {
            return switch (method) {
                case GOOGLE -> google(token.strip());
                case APPLE -> apple(token.strip());
                case FACEBOOK -> facebook(token.strip());
                // 游客不走平台令牌，进到这里说明登录方式传错了。
                case GUEST -> throw new BizException(ErrorCode.BAD_REQUEST, "登录方式不正确");
            };
        } catch (BizException ex) {
            throw ex;
        } catch (Exception ex) {
            // 验签、网络和声明解析失败都按登录失败，不把平台错误原文返回。
            throw new BizException(ErrorCode.AUTH_FAILED);
        }
    }

    private PlatformIdentityDTO dev(LoginMethod method, String token) {
        VoiceProperties.Auth auth = properties.getAuth();
        // 适配器没开或没配密钥时，任何令牌都走正式校验。
        if (!auth.isAllowDevAdapter() || auth.getDevSecret() == null || auth.getDevSecret().isBlank()) {
            return null;
        }
        String prefix = auth.getDevSecret() + " ";
        // 对不上开发前缀就当正式令牌，不能在这里报登录失败。
        if (token == null || !token.startsWith(prefix)) {
            return null;
        }
        return parseDev(method, token.substring(prefix.length()));
    }

    /**
     * 开发令牌：用户号、可选昵称、头像、邮箱，空格分隔。
     */
    private static PlatformIdentityDTO parseDev(LoginMethod method, String rest) {
        String[] parts = rest.split(" ", 4);
        // 开发令牌第一段是平台用户号，空了就没有身份可绑。
        if (parts.length == 0 || parts[0].isBlank()) {
            throw new BizException(ErrorCode.AUTH_FAILED);
        }
        return new PlatformIdentityDTO(method.name() + ":" + parts[0].strip(), part(parts, 1), part(parts, 2),
                part(parts, 3));
    }

    /**
     * 按下标取开发令牌分段。没有这一段时为空。
     */
    private static String part(String[] parts, int index) {
        return parts.length > index ? parts[index] : null;
    }

    private PlatformIdentityDTO google(String token) throws Exception {
        JWTClaimsSet claims = parse(token, GOOGLE_KEYS);
        String issuer = claims.getIssuer();
        // Google 有带协议和不带协议两种 iss，其它签发方不能当成 Google。
        if (!"https://accounts.google.com".equals(issuer) && !"accounts.google.com".equals(issuer)) {
            throw new BizException(ErrorCode.AUTH_FAILED);
        }
        requireAudience(claims, clientIds(properties.getAuth().getGoogle().getClientIds()));
        return new PlatformIdentityDTO(requireSubject(claims), claim(claims, "name"), claim(claims, "picture"),
                claim(claims, "email"));
    }

    private PlatformIdentityDTO apple(String token) throws Exception {
        JWTClaimsSet claims = parse(token, APPLE_KEYS);
        // 不是 Apple 签发的令牌不能拿来登录。
        if (!"https://appleid.apple.com".equals(claims.getIssuer())) {
            throw new BizException(ErrorCode.AUTH_FAILED);
        }
        requireAudience(claims, clientIds(properties.getAuth().getApple().getClientIds()));
        return new PlatformIdentityDTO(requireSubject(claims), null, null, claim(claims, "email"));
    }

    private PlatformIdentityDTO facebook(String token) throws Exception {
        if (jwt(token)) {
            JWTClaimsSet claims = parse(token, FACEBOOK_KEYS);
            // Limited Login 的 JWT 必须是 Facebook 自己签的。
            if (!"https://www.facebook.com".equals(claims.getIssuer())) {
                throw new BizException(ErrorCode.AUTH_FAILED);
            }
            requireAudience(claims, Set.of(properties.getAuth().getFacebook().getAppId()));
            return new PlatformIdentityDTO(requireSubject(claims), claim(claims, "name"), claim(claims, "picture"),
                    claim(claims, "email"));
        }
        String appId = properties.getAuth().getFacebook().getAppId();
        String appSecret = properties.getAuth().getFacebook().getAppSecret();
        // 访问令牌要靠应用密钥去 debug_token，没配就不能校验。
        if (appId == null || appId.isBlank() || appSecret == null || appSecret.isBlank()) {
            throw new BizException(ErrorCode.AUTH_FAILED);
        }
        String appToken = encode(appId) + "%7C" + encode(appSecret);
        JsonNode data = get("https://graph.facebook.com/debug_token?input_token=" + encode(token) + "&access_token=" + appToken).path("data");
        // 无效令牌，或令牌属于别的应用，都不能登录。
        if (!data.path("is_valid").asBoolean(false) || !appId.equals(data.path("app_id").asText())) {
            throw new BizException(ErrorCode.AUTH_FAILED);
        }
        String subject = data.path("user_id").asText("");
        // 没有平台用户号就无法绑定账号。
        if (subject.isBlank()) {
            throw new BizException(ErrorCode.AUTH_FAILED);
        }
        try {
            JsonNode me = get("https://graph.facebook.com/me?fields=id,email&access_token=" + encode(token.strip()));
            return new PlatformIdentityDTO(subject, null, null, text(me, "email"));
        } catch (Exception ex) {
            // 邮箱接口失败不影响已经校验过的身份，资料可以以后再补。
            return identity(subject);
        }
    }

    /**
     * 新建 Facebook 账号时补昵称和头像。身份令牌里已经带了资料时不再请求。
     *
     * @param token 客户端提交的身份令牌
     * @param identity 已经校验过的平台身份
     * @return 带昵称和头像的身份。取不到时保留原身份
     */
    public PlatformIdentityDTO facebookProfile(String token, PlatformIdentityDTO identity) {
        // JWT 和开发令牌的资料已经在校验里，访问令牌才需要再向 Graph 要头像。
        if (identity == null || token == null || jwt(token) || devToken(token)) {
            return identity;
        }
        try {
            JsonNode me = get("https://graph.facebook.com/me?fields=id,name,picture,email&access_token="
                    + encode(token.strip()));
            String email = text(me, "email");
            // 这次没要到邮箱就保留校验时已经拿到的，避免把已有邮箱清掉。
            if (email == null) {
                email = identity.email();
            }
            return new PlatformIdentityDTO(identity.subject(), text(me, "name"), text(me.path("picture").path("data"), "url"),
                    email);
        } catch (Exception ex) {
            // 补资料失败仍用已校验的身份，不能因为头像接口把登录打失败。
            return identity;
        }
    }

    /**
     * 只有用户号、没有平台资料时使用。
     */
    private static PlatformIdentityDTO identity(String subject) {
        return new PlatformIdentityDTO(subject, null, null, null);
    }

    /**
     * 读字符串声明。没有或类型不对时为空。
     */
    private static String claim(JWTClaimsSet claims, String name) {
        try {
            return claims.getStringClaim(name);
        } catch (java.text.ParseException ex) {
            // 声明类型不对时当没有这项资料，不让整次登录失败。
            return null;
        }
    }

    private boolean devToken(String token) {
        VoiceProperties.Auth auth = properties.getAuth();
        String secret = auth.getDevSecret();
        return auth.isAllowDevAdapter() && secret != null && !secret.isBlank() && token.startsWith(secret + " ");
    }

    private static String text(JsonNode node, String field) {
        String value = node.path(field).asText("");
        return value.isBlank() ? null : value;
    }

    private JWTClaimsSet parse(String token, String keys) throws Exception {
        DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
        processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, jwkSource(keys)));
        return processor.process(token, null);
    }

    /**
     * 同一密钥地址只建一次公钥源。首次验签才拉取，之后走 Nimbus 的缓存。
     */
    private JWKSource<SecurityContext> jwkSource(String keys) {
        return jwkSources.computeIfAbsent(keys, IdentityTokenManager::openJwkSource);
    }

    private static JWKSource<SecurityContext> openJwkSource(String keys) {
        try {
            return JWKSourceBuilder.<SecurityContext>create(URI.create(keys).toURL())
                    .retrying(true)
                    .refreshAheadCache(true)
                    .build();
        } catch (Exception ex) {
            // 公钥地址非法是配置错误，验签线程不能把它吞成登录失败后继续用空密钥。
            throw new IllegalStateException(ex);
        }
    }

    private static boolean jwt(String token) {
        return token.chars().filter(ch -> ch == '.').count() == 2;
    }

    private JsonNode get(String url) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5)).GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        // Graph 非 200 没有可解析的身份，按登录失败。
        if (response.statusCode() != 200) {
            throw new BizException(ErrorCode.AUTH_FAILED);
        }
        return JsonUtils.readRequired(json, response.body(), JsonNode.class);
    }

    private static void requireAudience(JWTClaimsSet claims, Set<String> allowed) {
        List<String> audience = claims.getAudience();
        // 没配客户端号，或令牌的 aud 对不上，说明这张令牌不是发给本应用的。
        if (allowed.isEmpty() || audience == null || audience.stream().noneMatch(allowed::contains)) {
            throw new BizException(ErrorCode.AUTH_FAILED);
        }
    }

    private static String requireSubject(JWTClaimsSet claims) {
        String subject = claims.getSubject();
        // 没有 sub 就无法对应平台用户，不能用别的声明凑一个用户号。
        if (subject == null || subject.isBlank()) {
            throw new BizException(ErrorCode.AUTH_FAILED);
        }
        return subject;
    }

    private static Set<String> clientIds(String raw) {
        // 没配客户端号时受众集合为空，后面的校验会一律拒绝。
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        return java.util.Arrays.stream(raw.split(",")).map(String::trim).filter(item -> !item.isEmpty()).collect(java.util.stream.Collectors.toSet());
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
