package com.voice.infrastructure.agora;

import com.voice.infrastructure.agora.model.AgoraChatUser;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * 声网 Agora Chat REST 与 Token。不签发 RTC Token。
 *
 * @author scx
 */
public interface AgoraChatClient {
    /** 向指定用户的 IM 黑名单添加一个对象。 */
    void block(String owner, String peer);

    /** 从指定用户的 IM 黑名单移除一个对象。 */
    void unblock(String owner, String peer);

    /**
     * 配置齐了才能调声网。
     */
    boolean ready();

    /**
     * 声网 App ID。未配置时为空。
     */
    String appId();

    /**
     * 签给 SDK 的 User Token。不要把 App Token 返回给客户端。
     *
     * @param username 声网 username
     * @param ttl      有效期
     * @return User Token
     */
    String userToken(String username, Duration ttl);

    /**
     * 注册 IM 用户。远端已存在时改查该用户。
     *
     * @param username 声网 username
     * @return 远端用户
     */
    AgoraChatUser register(String username);

    /**
     * 按 username 查询。
     *
     * @param username 声网 username
     * @return 远端用户。没有时为空
     */
    AgoraChatUser get(String username);

    /**
     * 封禁。用户立即下线，有 Token 也不能登录。
     */
    void deactivate(String username);

    /**
     * 解除封禁。
     */
    void activate(String username);

    /**
     * 强制当前连接下线。不能作废已签发的 User Token。
     */
    void disconnect(String username);

    /**
     * 注销声网 IM 用户。
     */
    void delete(String username);

    /**
     * 服务端发自定义消息。礼物等业务以后用，本期没有 APP 接口。
     *
     * @param from  发送方 username
     * @param to    接收方 username
     * @param event 自定义事件名
     * @param extra 扩展字段，可空
     */
    void sendCustom(String from, List<String> to, String event, Map<String, String> extra);
}
