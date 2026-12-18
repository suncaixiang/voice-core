package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.user.dao.UserMomentCommentMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.dataobject.UserMomentCommentDO;
import com.voice.user.enums.MomentCommentDeleteRole;
import com.voice.user.enums.MomentCommentStatus;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 评论两级挂载和软删。回复一律挂在一级评论下。
 *
 * @author scx
 */
@Component
public class MomentCommentSupport {
    /** 动态帖。用来改一级评论数。 */
    @Resource
    private UserMomentMapper moments;
    /** 评论。 */
    @Resource
    private UserMomentCommentMapper commentMapper;

    /**
     * 回复挂载。一级评论的 parent 和被回复者都为空。
     *
     * @author scx
     */
    static final class Hang {
        /** 所属一级评论主键。一级评论为空。 */
        private final Long parentId;
        /** 被回复用户 8 位号。一级评论为空。 */
        private final String replyToUserId;

        Hang(Long parentId, String replyToUserId) {
            this.parentId = parentId;
            this.replyToUserId = replyToUserId;
        }

        /**
         * 所属一级评论主键。一级评论为空。
         */
        Long getParentId() {
            return parentId;
        }

        /**
         * 被回复用户 8 位号。一级评论为空。
         */
        String getReplyToUserId() {
            return replyToUserId;
        }
    }

    /**
     * 把用户点到的评论收成一级挂载。不传 parent 就是一级评论。
     *
     * @param momentId          动态主键
     * @param requestedParentId 用户点到的评论。一级评论为空
     * @return 实际要写入的 parent 和被回复者
     */
    Hang hang(long momentId, Long requestedParentId) {
        // 不传 parent 就是一级评论，没有被回复者。
        if (requestedParentId == null) {
            return new Hang(null, null);
        }
        UserMomentCommentDO target = requireReplyTarget(momentId, requestedParentId);
        return new Hang(firstLevelId(target), target.getUserId());
    }

    /**
     * 软删这条评论。一级评论会带上挂在它下面的回复；回复只删自己。
     *
     * @param root       要删的评论
     * @param operatorId 删除人。App 为 8 位用户号，运营为后台账号主键
     * @param role       删评角色
     */
    void softDelete(UserMomentCommentDO root, String operatorId, MomentCommentDeleteRole role) {
        List<Long> ids = hangingIds(root);
        // 没有可删的主键时不改计数，避免空更新。
        if (ids.isEmpty()) {
            return;
        }
        LocalDateTime now = AppClock.now();
        boolean topLevelNormal = root.getParentId() == null
                && MomentCommentStatus.NORMAL.matches(root.getStatus());
        // markDeleted 只改仍是 NORMAL 的行。已经删过的一级评论不再扣计数。
        int deleted = commentMapper.markDeleted(ids, now, role.name(), operatorId, now);
        if (deleted > 0 && topLevelNormal) {
            moments.decrementCommentCount(root.getMomentId(), 1, now);
        }
    }

    /**
     * 要一起软删的主键。一级评论带上其下全部回复，回复没有更下层。
     */
    private List<Long> hangingIds(UserMomentCommentDO root) {
        List<Long> ids = new ArrayList<>();
        ids.add(root.getId());
        // 回复没有更下层，只删自己。一级评论才带上挂在下面的回复。
        if (root.getParentId() != null) {
            return ids;
        }
        for (UserMomentCommentDO child : commentMapper.listByParents(root.getMomentId(), List.of(root.getId()))) {
            ids.add(child.getId());
        }
        return ids;
    }

    /**
     * 被回复的评论必须属于本帖且未删除。
     */
    private UserMomentCommentDO requireReplyTarget(long momentId, long parentId) {
        UserMomentCommentDO target = commentMapper.selectById(parentId);
        // 别的帖、已删除或不存在的评论都不能当回复目标，避免挂到错误的一级下。
        if (target == null || !target.getMomentId().equals(momentId)
                || !MomentCommentStatus.NORMAL.matches(target.getStatus())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "回复的评论不存在");
        }
        return target;
    }

    /**
     * 回复要挂的一级评论。点的已是一级则用它自己，点的是回复则用那条回复的 parent。
     */
    private long firstLevelId(UserMomentCommentDO target) {
        // 点到的已经是一级评论，回复就挂在它自己下面。
        if (target.getParentId() == null) {
            return target.getId();
        }
        UserMomentCommentDO first = commentMapper.selectById(target.getParentId());
        // 点到回复时要挂到它的一级上。一级已删、跨帖或自己也是回复，这条回复不能再挂。
        if (first == null || !first.getMomentId().equals(target.getMomentId())
                || !MomentCommentStatus.NORMAL.matches(first.getStatus())
                || first.getParentId() != null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "回复的评论不存在");
        }
        return first.getId();
    }
}
