package com.voice.user.service.impl;

import org.springframework.transaction.annotation.Isolation;
import com.voice.user.service.UserBlacklistService;
import com.voice.common.api.OffsetPage;
import com.voice.common.api.PageResult;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.config.service.SensitiveWordService;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserMomentImageMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.MomentDeletedByType;
import com.voice.user.enums.MomentStatus;
import com.voice.user.model.AdminMomentCommentView;
import com.voice.user.model.AdminMomentQuery;
import com.voice.user.model.AdminMomentView;
import com.voice.user.model.MomentCommentView;
import com.voice.user.model.MomentLikeView;
import com.voice.user.model.MomentQuery;
import com.voice.user.model.MomentView;
import com.voice.user.model.command.CreateMomentCommentCommand;
import com.voice.user.model.command.PublishMomentCommand;
import com.voice.user.service.MomentService;
import com.voice.user.util.MomentTexts;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 动态发布、互动和删除。图片审核结论由 {@link MomentImageReviewServiceImpl} 写回。
 *
 * @author scx
 */
@Service
public class MomentServiceImpl implements MomentService {
    /** 个人拉黑与双向互动权限。 */
    @jakarta.annotation.Resource
    private UserBlacklistService blacklist;

    /** 评论的新增、回复和删除。 */
    @Resource
    private MomentCommentWriter commentWriter;
    /** 点赞关系与计数。 */
    @Resource
    private MomentLikeWriter likeWriter;
    /** 动态帖。 */
    @Resource
    private UserMomentMapper moments;
    /** 动态图。 */
    @Resource
    private UserMomentImageMapper images;

    /** 用户账号。 */
    @Resource
    private UserAccountMapper accounts;
    /** 客户端列表和详情。 */
    @Resource
    private MomentViewSupport views;
    /** 运营后台列表。不复用客户端视图。 */
    @Resource
    private AdminMomentSupport adminViews;

    /** 按资源顺序占用并建立图片审核。 */
    @Resource
    private MomentImageWriter imageWriter;
    /** 正文和评论里的屏蔽词。 */
    @Resource
    private SensitiveWordService sensitiveWords;

    /**
     * 有图先待审核，纯文字直接完成。图片在事务提交后做机器初审。
     */
    @Override
    @Transactional
    public void publish(PublishMomentCommand command) {
        String content = MomentTexts.content(command.getContent());
        List<String> objectKeys = MomentTexts.objectKeys(command.getObjectKeys());
        if (content == null && objectKeys.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请填写文字或上传图片");
        }
        UserAccountDO author = MomentChecks.requireOperator(accounts.getByUserId(command.getUserId()));
        LocalDateTime now = AppClock.now();
        UserMomentDO row = new UserMomentDO();
        row.setUserId(author.getUserId());
        // 屏蔽词替换后保存，不因敏感词整单拒绝。
        row.setContent(content == null ? null : sensitiveWords.mask(content));
        row.setImageCount(objectKeys.size());
        row.setLikeCount(0);
        row.setCommentCount(0);
        // 纯文字没有图要审，直接进广场。有图先只在主页可见。
        row.setStatus(objectKeys.isEmpty() ? MomentStatus.COMPLETED.name() : MomentStatus.PENDING.name());
        row.setCreated(now);
        moments.insert(row);
        if (!objectKeys.isEmpty()) {
            imageWriter.bind(row.getId(), objectKeys, now);
        }
    }

    /**
     * 广场只看审核完成、作者仍在且未注销的帖。
     */
    @Override
    public PageResult<MomentView> square(MomentQuery query) {
        // 不按关注或点赞过滤。viewer 用来填 liked 和能否关注。作者已删时不返回空 userId。
        return views.pageSquare(query.getCursor(), query.getSize(), query.getViewerUserId(), query.getViewerStatus());
    }

    /**
     * 只看关注的人已审完的帖。
     */
    @Override
    public PageResult<MomentView> following(MomentQuery query) {
        return views.pageFollowing(requireViewer(query), query.getCursor(), query.getSize(), query.getViewerStatus());
    }

    /** 只看和当前用户互相关注的好友动态。 */
    @Override
    public PageResult<MomentView> friends(MomentQuery query) {
        return views.pageFriends(requireViewer(query), query.getCursor(), query.getSize(), query.getViewerStatus());
    }

    /** 关系名单只允许登录人查询，不能回退为匿名广场。 */
    private static String requireViewer(MomentQuery query) {
        if (query.getViewerUserId() == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return query.getViewerUserId();
    }

    /**
     * 主页看该用户未删除的帖，仅本人含上传中。
     */
    @Override
    public PageResult<MomentView> profile(String userId, MomentQuery query) {
        if (blacklist.restricted(requireViewer(query), userId)) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        UserAccountDO author = accounts.getByUserId(userId);
        if (author == null || AccountStatus.CANCELLED.matches(author.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        // 仅本人主页含待审帖，审核结束后拒绝位显示默认图。
        return views.pageProfile(author.getUserId(), query.getCursor(), query.getSize(), query.getViewerUserId(), query.getViewerStatus());
    }

    /**
     * 未删除动态才能看详情。
     */
    @Override
    public MomentView get(long id, String viewerUserId, String viewerStatus) {
        UserMomentDO row = visibleMoment(id, viewerUserId);
        UserAccountDO author = MomentChecks.author(accounts.getByUserId(row.getUserId()));
        return views.detailView(row, author, images.listByMomentId(id), views.liked(viewerUserId, id),
                viewerUserId, viewerStatus, views.relationOf(viewerUserId, author.getUserId()));
    }

    /**
     * 作者软删。已经删除时直接成功。
     */
    @Override
    @Transactional
    public void deleteByAuthor(long id, String userId) {
        UserMomentDO row = requireMoment(id);
        // 作者才能删自己的帖。别人的动态不能靠这个接口软删。
        if (!row.getUserId().equals(userId)) {
            throw new BizException(ErrorCode.FORBIDDEN, "不能删除别人的动态");
        }
        markMomentDeleted(row, MomentDeletedByType.ACCOUNT, userId);
    }

    /**
     * 运营软删。已经删除时直接成功。
     */
    @Override
    public void deleteByAdmin(long id, long adminId) {
        markMomentDeleted(requireMoment(id), MomentDeletedByType.ADMIN, String.valueOf(adminId));
    }

    /**
     * 后台可按用户号和状态筛选，含已删除。作者账号已不存在的不返回，避免 userId 为空。
     */
    @Override
    public OffsetPage<AdminMomentView> adminPage(AdminMomentQuery query) {
        return adminViews.adminPage(query);
    }

    /**
     * 未删除动态才能点赞。已经赞过不再加计数。
     */
    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void like(long id, String userId) {
        MomentChecks.requireOperator(accounts.getByUserId(userId));
        var author = visibleMoment(id, null).getUserId();
        blacklist.lockInteraction(userId, List.of(author));
        likeWriter.like(id, userId);
    }

    /**
     * 只取消本人的赞。没有赞过不报错。
     */
    @Override
    @Transactional
    public void unlike(long id, String userId) {
        visibleMoment(id, null);
        likeWriter.unlike(id, userId);
    }

    /** 点赞名单只对已发布且作者仍可见的动态开放。 */
    @Override
    public PageResult<MomentLikeView> likes(long momentId, String cursor, Integer size) {
        // 作者可预览的待审动态尚未开放互动，不能通过名单绕过动态可见性校验。
        var moment = visibleMoment(momentId, null);
        MomentChecks.author(accounts.getByUserId(moment.getUserId()));
        return views.pageLikes(momentId, cursor, size);
    }

    /**
     * 回复一律挂在一级评论下。点的是某条回复时，parent 改成那条回复所属的一级评论。
     */
    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void addComment(CreateMomentCommentCommand command) {
        commentWriter.addComment(command);
    }

    /**
     * App 只返回未删除评论。已删帖不能看。
     */
    @Override
    public PageResult<MomentCommentView> comments(long momentId, String cursor, Integer size) {
        // 已删帖对外按不存在处理，评论列表也不返回。
        visibleMoment(momentId, null);
        return views.pageComments(momentId, cursor, size);
    }

    /**
     * 运营列表含已删除评论。动态必须存在。不复用客户端评论视图。
     */
    @Override
    public OffsetPage<AdminMomentCommentView> adminComments(long momentId, Integer page, Integer size) {
        requireMoment(momentId);
        return adminViews.adminComments(momentId, page, size);
    }

    /**
     * 评论本人或动态作者可删。删一级评论时一并软删其下回复。
     */
    @Override
    @Transactional
    public void deleteCommentByApp(long commentId, String userId) {
        commentWriter.deleteCommentByApp(commentId, userId);
    }

    /**
     * 运营删评。删一级评论时一并软删其下回复。
     */
    @Override
    public void deleteCommentByAdmin(long commentId, long adminId) {
        commentWriter.deleteCommentByAdmin(commentId, adminId);
    }

    /**
     * 软删动态。已经删除时不改。
     */
    private void markMomentDeleted(UserMomentDO row, MomentDeletedByType type, String operatorId) {
        // 已经删除时直接成功，不改删除人和删除时间。
        if (MomentStatus.DELETED.matches(row.getStatus())) {
            return;
        }
        moments.markDeleted(row.getId(), AppClock.now(), type.name(), operatorId);
    }

    /**
     * 上传中仅作者可看详情，公开互动只接受已完成动态。
     */
    private UserMomentDO visibleMoment(long id, String viewerUserId) {
        UserMomentDO row = requireMoment(id);
        // 失败和删除统一按不存在处理，避免通过详情或互动泄露内容。
        boolean ownPending = MomentStatus.PENDING.matches(row.getStatus()) && row.getUserId().equals(viewerUserId);
        if (!MomentStatus.COMPLETED.matches(row.getStatus()) && !ownPending) {
            throw new BizException(ErrorCode.NOT_FOUND, "动态不存在");
        }
        return row;
    }

    /**
     * 按主键取动态。没有这条记录时拒绝。
     */
    private UserMomentDO requireMoment(long id) {
        return MomentChecks.existing(moments.selectById(id));
    }
}
