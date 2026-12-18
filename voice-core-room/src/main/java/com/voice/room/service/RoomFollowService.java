package com.voice.room.service;

import com.voice.common.api.PageResult;
import com.voice.room.model.RoomFollowerView;
import com.voice.room.model.RoomListQuery;
import com.voice.room.model.RoomView;

/**
 * 房间关注。收藏式写边，不记粉丝数、流水和红点。
 *
 * @author scx
 */
public interface RoomFollowService {
    /**
     * 关注一间未解散的房间。已关注仍成功。允许关注自己的房间。
     *
     * @param userId 当前登录的 8 位用户号
     * @param roomNo 7 位房间号
     */
    void follow(String userId, String roomNo);

    /**
     * 取消关注。没有这条关系、房间不存在或已解散都成功。
     *
     * @param userId 当前登录的 8 位用户号
     * @param roomNo 7 位房间号
     */
    void unfollow(String userId, String roomNo);

    /**
     * 我关注的未解散房间。按关注时间倒序，封面和在线成员展示规则与首页相同。
     *
     * @param userId 当前登录的 8 位用户号
     * @param query  游标和条数
     * @return 一页
     */
    PageResult<RoomView> listFollowing(String userId, RoomListQuery query);

    /**
     * 某间未解散房间的关注人。按关注时间倒序。只出未注销账号。
     *
     * @param roomNo 7 位房间号
     * @param query  游标和条数
     * @return 一页
     */
    PageResult<RoomFollowerView> listFollowers(String roomNo, RoomListQuery query);
}
