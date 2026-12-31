package com.voice.user.service;

import com.voice.user.enums.UserRelationStatus;
import com.voice.user.model.RelationListQuery;
import com.voice.user.model.RelationListResult;
import com.voice.user.model.UserStatisticsView;

import java.util.Collection;
import java.util.Map;

/**
 * 关注、取关、移除粉丝、名单和统计。名单只有本人能看。
 *
 * @author scx
 */
public interface UserRelationService {
    /**
     * 关注对方。双方都必须是正常账号。已关注仍成功。发起者由调用方传入，禁止客户端指定。
     * 边、流水、数量、红点同一事务。持有双方账号锁后校验关注和好友上限。
     *
     * @param fromUserId   发起者 8 位用户号
     * @param targetUserId 对方 8 位用户号
     */
    void follow(String fromUserId, String targetUserId);

    /**
     * 取消关注。没有关系则成功。发起者封禁或对方已注销时仍可取消。不产红点、不通知对方。
     * 删边、取关流水、数量同一事务。
     *
     * @param fromUserId   发起者 8 位用户号
     * @param targetUserId 对方 8 位用户号
     */
    void unfollow(String fromUserId, String targetUserId);

    /**
     * 移除粉丝。删掉对方指向自己的关注边。没有这条边则成功。
     * 发起者封禁或对方已注销时仍可移除。不产红点、不通知对方。
     *
     * @param fromUserId   发起者 8 位用户号，被关注的人
     * @param targetUserId 对方 8 位用户号，粉丝
     */
    void removeFollower(String fromUserId, String targetUserId);

    /**
     * 登录者看对方的关系。
     *
     * @param fromUserId 登录者
     * @param targetUserId  对方 8 位用户号
     * @return 关系
     */
    UserRelationStatus relation(String fromUserId, String targetUserId);

    /**
     * 登录者看一批人的关系。
     *
     * @param fromUserId 登录者
     * @param peerIds       对方 8 位用户号
     * @return 用户号到关系
     */
    Map<String, UserRelationStatus> batchRelation(String fromUserId, Collection<String> peerIds);

    /**
     * 本人关注名单。
     *
     * @param query 本人用户号、可选关键词、游标和条数
     * @return 名单和关注红点快照
     */
    RelationListResult listFollowing(RelationListQuery query);

    /**
     * 本人粉丝名单。
     *
     * @param query 本人用户号、可选关键词、游标和条数
     * @return 名单和粉丝红点快照
     */
    RelationListResult listFollower(RelationListQuery query);

    /**
     * 本人好友名单。
     *
     * @param query 本人用户号、可选关键词、游标和条数
     * @return 名单和好友红点快照
     */
    RelationListResult listFriend(RelationListQuery query);

    /**
     * 取统计。没有统计行时按 0。
     *
     * @param userId 8 位用户号
     * @return 三个数量
     */
    UserStatisticsView statistics(String userId);

    /**
     * 批量统计。没有的用户号不出现。
     *
     * @param userIds 8 位用户号
     * @return 用户号到统计
     */
    Map<String, UserStatisticsView> batchStatistics(Collection<String> userIds);

    /**
     * 按有效关注重算关注数和粉丝数，按本人好友名单重算好友数。校准不写红点。
     *
     * @param userId 8 位用户号
     */
    void recalculate(String userId);

    /**
     * 分批校准。从 afterId 之后取一批，禁止一次加载全表。
     *
     * @param afterId 上一批最后一个主键。从头扫时传 0
     * @param limit   本批条数
     * @return 本批最后一个主键。没有数据时为空
     */
    Long recalculateBatch(long afterId, int limit);
}
