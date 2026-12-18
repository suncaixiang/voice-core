package com.voice.user.service;

import com.voice.common.api.PageResult;
import com.voice.user.model.OnlineUserView;
import com.voice.user.model.PresenceConnectResult;
import com.voice.user.model.PresenceDisconnectResult;
import com.voice.user.model.PresenceHeartbeatResult;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 用户实时在线。状态只看 Redis，心跳不写 MySQL。App、Admin、WebSocket 都调这里。
 *
 * @author scx
 */
public interface UserPresenceService {
    /**
     * 登记一条连接。会话必须仍是当前登录会话。
     *
     * @param userId  8 位用户号
     * @param sessionId  当前登录会话编号
     * @param instanceId 本机 WebSocket 实例号
     * @return 连接编号、到期时间和是否刚上线
     */
    PresenceConnectResult connect(String userId, String sessionId, String instanceId);

    /**
     * 刷新一条连接的有效期。会话或连接已失效时拒绝，不把人拉回在线。
     *
     * @param userId    8 位用户号
     * @param sessionId    当前登录会话编号
     * @param connectionId 服务端下发的连接编号
     * @return 接受时带新的到期时间
     */
    PresenceHeartbeatResult heartbeat(String userId, String sessionId, String connectionId);

    /**
     * 只去掉当前这条连接。找不到则空操作。旧连接不得删掉新连接。
     *
     * @param userId    8 位用户号
     * @param sessionId    当前登录会话编号
     * @param connectionId 要去掉的连接编号
     * @return 是否因此全部离线
     */
    PresenceDisconnectResult disconnect(String userId, String sessionId, String connectionId);

    /**
     * 该用户当前是否有仍有效的连接。Redis 失败时抛出，不准标成离线。
     *
     * @param userId 8 位用户号
     * @return 仍在线为 true
     */
    boolean isOnline(String userId);

    /**
     * 按本页作者用户号一次查询在线。失败时抛出，不准把全员标成离线。
     *
     * @param userIds 8 位用户号
     * @return 用户号到是否在线
     */
    Map<String, Boolean> batchIsOnline(Collection<String> userIds);

    /**
     * 当前仍有效的在线人数。过期成员不计入。
     *
     * @return 人数
     */
    long countOnlineUsers();

    /** 全站在线用户。按最近上线顺序倒序，用登录时核验的用户号和状态判断能否关注。 */
    PageResult<OnlineUserView> onlineUsers(String viewer, String viewerStatus, String cursor, Integer size);

    /**
     * 当前仍有效的 8 位用户号页。后台筛选以后用。
     *
     * @param offset 跳过条数
     * @param limit  本页条数，受配置上限约束
     * @return 8 位用户号
     */
    List<String> listOnlineUserIds(long offset, int limit);

    /**
     * 退出或注销后清理旧连接，如果已有新登录则忽略迟到的清理。
     *
     * @param userId 8 位用户号
     */
    void invalidateByLogout(String userId);

    /**
     * 新登录仍有效时清掉旧连接，按实际清理的登录编号定向通知。
     *
     * @param userId    8 位用户号
     * @param newSessionId 新登录会话编号
     */
    void invalidateByReplace(String userId, String newSessionId);

    /**
     * 清掉已到期的全局成员。最后一条连接超时会写最近下线时间。
     *
     * @return 本次变为离线的 8 位用户号
     */
    List<String> cleanupExpired();

    /**
     * 跨实例踢人使用的 Redis 频道。
     *
     * @return 带 hash tag 的频道名
     */
    String kickChannel();

    /**
     * 跨实例业务推送使用的 Redis 频道。
     *
     * @return 带 hash tag 的频道名
     */
    String pushChannel();

    /**
     * 把出站帧发给各 WebSocket 实例。失败抛出，不改在线状态。
     *
     * @param payload 推送载荷
     */
    void publishPush(String payload);
}
