package com.voice.user.service.impl;

import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserFollowMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserFollowDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.enums.UserRelationStatus;
import com.voice.user.model.RelationEdge;
import com.voice.user.model.RelationMember;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * 名单组装。账号、关系和边一次查出，不循环查库。
 *
 * @author scx
 */
@Component
public class RelationListSupport {
    /** 账号。 */
    @Resource
    private UserAccountMapper accounts;
    /** 关注边。 */
    @Resource
    private UserFollowMapper follows;

    /**
     * 按 8 位用户号批量取账号。空号丢掉，保持传入顺序。
     *
     * @param userIds 8 位用户号
     * @return 用户号到账号
     */
    Map<String, UserAccountDO> accountsByUserId(Collection<String> userIds) {
        LinkedHashSet<String> unique = uniqueIds(userIds);
        // 去重后没有用户号，不必查账号表。
        if (unique.isEmpty()) {
            return Map.of();
        }
        Map<String, UserAccountDO> result = new ConcurrentHashMap<>();
        for (UserAccountDO account : accounts.listByUserIds(List.copyOf(unique))) {
            // 没有展示号的行无法放进按用户号索引的结果。
            if (account.getUserId() != null) {
                result.put(account.getUserId(), account);
            }
        }
        return result;
    }

    /** 动态和在线列表的关注按钮规则。是否允许实际关注由写入入口校验。 */
    static boolean followable(String viewer, String viewerStatus, UserAccountDO target, UserRelationStatus relation) {
        // 所有查看者都不能关注游客。匿名广场仍可对正常正式账号展示登录引导。
        if (!AccountType.REGULAR.matches(target.getAccountType()) || !AccountStatus.NORMAL.matches(target.getStatus())) {
            return false;
        }
        if (viewer == null) {
            return true;
        }
        if (!AccountStatus.NORMAL.matches(viewerStatus) || viewer.equals(target.getUserId())) {
            return false;
        }
        // 对方单向关注我时仍可回关。已关注对方或已互关时隐藏按钮。
        return relation == null || relation == UserRelationStatus.NONE || relation == UserRelationStatus.FOLLOWED;
    }

    /**
     * 登录者看这批人的关系。自己和自己不算。两边边一次查出，不循环查库。
     *
     * @param userId  登录者 8 位用户号
     * @param peerIds 对方 8 位用户号
     * @return 用户号到关系
     */
    public Map<String, UserRelationStatus> relations(String userId, Collection<String> peerIds) {
        LinkedHashSet<String> unique = uniquePeers(userId, peerIds);
        Map<String, UserRelationStatus> result = new ConcurrentHashMap<>();
        for (String id : unique) {
            // 先按无关系占位。下面查到边再覆盖，缺边的人不会漏。
            result.put(id, UserRelationStatus.NONE);
        }
        // 去掉自己和空号后没有对方，关系保持空映射，不必查边。
        if (unique.isEmpty()) {
            return result;
        }
        Set<String> following = new HashSet<>();
        Set<String> followed = new HashSet<>();
        collectEdges(userId, unique, following, followed);
        for (String id : unique) {
            result.put(id, UserRelationStatus.of(following.contains(id), followed.contains(id)));
        }
        return result;
    }

    /**
     * 把关注边转成名单项。账号、关系和边一次查出。缺账号的边丢掉。
     *
     * @param userId          本人 8 位用户号
     * @param rows            本页关注边
     * @param peerIdOf 从本页关系中提取对方用户号
     * @return 名单项
     */
    List<RelationMember> members(String userId, List<UserFollowDO> rows, Function<UserFollowDO, String> peerIdOf) {
        List<String> peerIds = new ArrayList<>(rows.size());
        for (UserFollowDO row : rows) {
            // 关注列表的对方是被关注人，粉丝列表的对方是关注人。
            peerIds.add(peerIdOf.apply(row));
        }
        Map<String, UserAccountDO> byUserId = accountsByUserId(peerIds);
        Map<String, UserRelationStatus> statuses = relations(userId, peerIds);
        List<RelationMember> items = new ArrayList<>(rows.size());
        for (UserFollowDO row : rows) {
            String peerId = peerIdOf.apply(row);
            UserAccountDO account = byUserId.get(peerId);
            // 边还在但账号已经不在时，名单里不留空用户。
            if (account == null) {
                continue;
            }
            RelationMember item = new RelationMember();
            item.setUserId(account.getUserId());
            item.setNickname(account.getNickname());
            item.setAvatarKey(account.getAvatarKey());
            item.setRelationStatus(statuses.getOrDefault(peerId, UserRelationStatus.NONE));
            item.setRelationCreatedAt(row.getCreated());
            items.add(item);
        }
        return items;
    }

    /**
     * 去掉空号，保持传入顺序。
     */
    private static LinkedHashSet<String> uniqueIds(Collection<String> ids) {
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        // 调用方没传集合时按没有人查。
        if (ids == null) {
            return unique;
        }
        for (String id : ids) {
            // 空号对不上账号，丢掉并保住其余号的顺序。
            if (id != null && !id.isBlank()) {
                unique.add(id);
            }
        }
        return unique;
    }

    /**
     * 去掉自己和空号。自己和自己没有关系。
     */
    private static LinkedHashSet<String> uniquePeers(String userId, Collection<String> peerIds) {
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        if (peerIds == null) {
            return unique;
        }
        for (String id : peerIds) {
            // 自己和自己没有关系，空号也不查边。
            if (id != null && !id.isBlank() && !id.equals(userId)) {
                unique.add(id);
            }
        }
        return unique;
    }

    /**
     * 一次查出本页两边的关注边，分别放进我关注的、关注我的。
     *
     * @param userId    登录者 8 位用户号
     * @param unique    对方 8 位用户号
     * @param following 我关注的人，调用方传入空集合
     * @param followed  关注我的人，调用方传入空集合
     */
    private void collectEdges(String userId, Set<String> unique, Set<String> following, Set<String> followed) {
        for (RelationEdge edge : follows.listEdges(userId, List.copyOf(unique))) {
            // 关注人是登录者时这条边算我关注的，否则算关注我的。
            if (userId.equals(edge.getFollowerId())) {
                following.add(edge.getFollowingId());
            } else {
                followed.add(edge.getFollowerId());
            }
        }
    }
}
