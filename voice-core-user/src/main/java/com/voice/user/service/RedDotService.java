package com.voice.user.service;

import com.voice.user.enums.RedDotType;
import com.voice.user.model.RedDotSnapshot;

import java.util.List;

/**
 * 个人中心红点。客户端不能造红点，只能读和已读。
 *
 * @author scx
 */
public interface RedDotService {
    /**
     * 最新版本加一。没有这一行时从 0 开始。
     *
     * @param userId 8 位用户号
     * @param type      红点类型
     * @return 加一后的快照
     */
    RedDotSnapshot markUnread(String userId, RedDotType type);

    /**
     * 已读版本向前推进。不能超过最新版本，也不能回退。
     *
     * @param userId   8 位用户号
     * @param type        红点类型
     * @param readVersion 客户端上报的已读版本
     * @return 推进后的快照
     */
    RedDotSnapshot markRead(String userId, RedDotType type, long readVersion);

    /**
     * 取一类红点。没有这一行时两个版本都是 0。
     *
     * @param userId 8 位用户号
     * @param type      红点类型
     * @return 快照
     */
    RedDotSnapshot get(String userId, RedDotType type);

    /**
     * 取这个用户三类红点。没有的类型按版本 0。
     *
     * @param userId 8 位用户号
     * @return 关注、粉丝、好友三类
     */
    List<RedDotSnapshot> list(String userId);
}
