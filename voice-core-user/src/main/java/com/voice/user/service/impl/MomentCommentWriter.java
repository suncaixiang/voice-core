package com.voice.user.service.impl;

import com.voice.user.service.UserBlacklistService;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.config.service.SensitiveWordService;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserMomentCommentMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserMomentCommentDO;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.enums.MomentCommentDeleteRole;
import com.voice.user.enums.MomentCommentStatus;
import com.voice.user.enums.MomentStatus;
import com.voice.user.model.command.CreateMomentCommentCommand;
import com.voice.user.util.MomentTexts;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 评论两级挂载和软删。回复一律挂在一级评论下。
 *
 * @author scx
 */
@Component
class MomentCommentWriter {
    /** 个人拉黑与双向互动权限。 */
    @jakarta.annotation.Resource
    private UserBlacklistService blacklist;

    /** 新增时校验评论人。 */
    @Resource
    private UserAccountMapper accounts;
    /** 评论内容过滤。 */
    @Resource
    private SensitiveWordService sensitiveWords;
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
     * @param clicked 用户点到的评论。一级评论为空
     * @return 实际要写入的 parent 和被回复者
     */
    Hang hang(long momentId, UserMomentCommentDO clicked) {
        // 不传 parent 就是一级评论，没有被回复者。
        if (clicked == null) {
            return new Hang(null, null);
        }
        Long requestedParentId = clicked.getId();
        Long rootId = clicked.getParentId() == null ? requestedParentId : clicked.getParentId();
        UserMomentCommentDO root = active(momentId, rootId);
        if (root.getParentId() != null) {
            throw missing();
        }
        if (rootId.equals(requestedParentId)) {
            return new Hang(rootId, root.getUserId());
        }
        UserMomentCommentDO reply = active(momentId, requestedParentId);
        if (!rootId.equals(reply.getParentId())) {
            throw missing();
        }
        return new Hang(rootId, reply.getUserId());
    }

    /** 定位实际互动对象，普通查询不能代替后续对内容状态的加锁复核。 */
    private UserMomentCommentDO lockParticipants(CreateMomentCommentCommand command) {
        // 先按用户号锁定动态作者及真实点击的评论作者，再按原顺序锁内容、复核删除状态。
        var post = moments.selectById(command.getMomentId());
        if (post == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "动态不存在");
        }
        var targets = new java.util.TreeSet<String>();
        targets.add(post.getUserId());
        UserMomentCommentDO clicked = null;
        if (command.getParentId() != null) {
            clicked = commentMapper.selectById(command.getParentId());
            if (clicked == null || !post.getId().equals(clicked.getMomentId())) {
                throw missing();
            }
            targets.add(clicked.getUserId());
        }
        blacklist.lockInteraction(command.getUserId(), targets);
        return clicked;
    }

    /** 当前读与软删除互斥，不能使用事务开始时的旧快照。 */
    private UserMomentCommentDO active(long momentId, long id) {
        UserMomentCommentDO row = commentMapper.share(momentId, id);
        if (row == null || !MomentCommentStatus.NORMAL.matches(row.getStatus())) {
            throw missing();
        }
        return row;
    }

    /** 已删除与跨动态引用均沿用原业务错误。 */
    private static BizException missing() {
        return new BizException(ErrorCode.BAD_REQUEST, "回复的评论不存在");
    }

    /** 删除顺序统一为动态、根评论、目标回复，两个入口共用相同事务规则。 */
    void softDelete(UserMomentCommentDO target, String operatorId, MomentCommentDeleteRole role) {
        long momentId = target.getMomentId();
        if (target.getParentId() == null) {
            // 一级计数需要写动态，不能先取共享锁再升级。
            moments.lockForUpdate(momentId);
        } else {
            moments.share(momentId);
            commentMapper.share(momentId, target.getParentId());
        }
        LocalDateTime now = AppClock.now();
        int changed = commentMapper.markDeleted(momentId, target.getId(), now, role.name(), operatorId);
        if (changed == 1 && target.getParentId() == null) {
            commentMapper.deleteReplies(momentId, target.getId(), now, role.name(), operatorId);
            moments.decrementCommentCount(momentId);
        }
    }

    /**
     * 回复一律挂在一级评论下。点的是某条回复时，parent 改成那条回复所属的一级评论。
     */
    void addComment(CreateMomentCommentCommand command) {
        // 游客不能评论或回复，在过滤内容和获取动态行锁前拒绝。
        UserAccountDO author = MomentChecks.requireOperator(accounts.getByUserId(command.getUserId()));
        String content = sensitiveWords.mask(MomentTexts.comment(command.getContent()));
        var clicked = lockParticipants(command);
        // 一级评论会改变计数。回复只需保护动态状态，允许多个线程并发回复。
        UserMomentDO moment = command.getParentId() == null ? moments.lockForUpdate(command.getMomentId())
                : moments.share(command.getMomentId());
        if (moment == null || !MomentStatus.COMPLETED.matches(moment.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "动态不存在");
        }
        Hang hang = hang(moment.getId(), clicked);
        LocalDateTime now = AppClock.now();
        UserMomentCommentDO row = new UserMomentCommentDO();
        row.setMomentId(moment.getId());
        row.setUserId(author.getUserId());
        row.setContent(content);
        row.setParentId(hang.getParentId());
        row.setReplyToUserId(hang.getReplyToUserId());
        row.setStatus(MomentCommentStatus.NORMAL.name());
        row.setCreated(now);
        commentMapper.insert(row);
        // 动态上的评论数只统计一级。回复不改这个数字。
        if (hang.getParentId() == null) {
            MomentChecks.countChanged(moments.incrementCommentCount(moment.getId()));
        }
    }

    /**
     * 评论本人或动态作者可删。删一级评论时一并软删其下回复。
     */
    void deleteCommentByApp(long commentId, String userId) {
        UserMomentCommentDO comment = requireComment(commentId);
        UserMomentDO moment = MomentChecks.existing(moments.selectById(comment.getMomentId()));
        MomentCommentDeleteRole role;
        // 同为账号删除时用角色区分本人和楼主，运营走另一条接口。
        if (comment.getUserId().equals(userId)) {
            role = MomentCommentDeleteRole.SELF;
        } else if (moment.getUserId().equals(userId)) {
            role = MomentCommentDeleteRole.MOMENT_OWNER;
        } else {
            throw new BizException(ErrorCode.FORBIDDEN, "不能删除这条评论");
        }
        softDelete(comment, userId, role);
    }

    /**
     * 运营删评。删一级评论时一并软删其下回复。
     */
    void deleteCommentByAdmin(long commentId, long adminId) {
        softDelete(requireComment(commentId), String.valueOf(adminId), MomentCommentDeleteRole.ADMIN);
    }

    /**
     * 按主键取评论。没有这条记录时拒绝。
     */
    private UserMomentCommentDO requireComment(long id) {
        UserMomentCommentDO row = commentMapper.selectById(id);
        // 评论主键不存在时不能继续删或回复。
        if (row == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "评论不存在");
        }
        return row;
    }
}
