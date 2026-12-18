package com.voice.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.voice.common.api.OffsetPage;
import com.voice.common.api.PageQuery;
import com.voice.common.api.PageResult;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.config.service.SensitiveWordService;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.MediaResourceStatus;
import com.voice.user.dao.UserMomentCommentMapper;
import com.voice.user.dao.UserMomentImageMapper;
import com.voice.user.dao.UserMomentLikeMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.dataobject.UserMomentCommentDO;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.dataobject.UserMomentImageDO;
import com.voice.user.enums.MomentCommentDeleteRole;
import com.voice.user.enums.MomentCommentStatus;
import com.voice.user.enums.MomentDeletedByType;
import com.voice.user.enums.MomentImageStatus;
import com.voice.user.enums.MomentStatus;
import com.voice.user.model.AdminMomentCommentView;
import com.voice.user.model.AdminMomentQuery;
import com.voice.user.model.AdminMomentView;
import com.voice.user.model.MomentCommentView;
import com.voice.user.model.MomentQuery;
import com.voice.user.model.MomentView;
import com.voice.user.model.command.CreateMomentCommentCommand;
import com.voice.user.model.command.PublishMomentCommand;
import com.voice.user.service.MomentService;
import com.voice.user.util.MomentTexts;
import com.voice.user.service.MediaResourceService;
import com.voice.user.service.MediaReviewService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 动态发布、互动和删除。图片审核结论由 {@link MomentImageReviewServiceImpl} 写回。
 *
 * @author scx
 */
@Service
public class MomentServiceImpl implements MomentService {
    /** 动态帖。 */
    @Resource
    private UserMomentMapper moments;
    /** 动态图。 */
    @Resource
    private UserMomentImageMapper images;
    /** 点赞。 */
    @Resource
    private UserMomentLikeMapper likes;
    /** 评论。 */
    @Resource
    private UserMomentCommentMapper commentMapper;
    /** 用户账号。 */
    @Resource
    private UserAccountMapper accounts;
    /** 客户端列表和详情。 */
    @Resource
    private MomentViewSupport views;
    /** 运营后台列表。不复用客户端视图。 */
    @Resource
    private AdminMomentSupport adminViews;
    /** 评论两级挂载和软删。 */
    @Resource
    private MomentCommentSupport commentSupport;
    /** 图片资源。发布时确认对象键属于动态场景且尚未绑定。 */
    @Resource
    private MediaResourceService resources;
    /** 发布有图动态时打开审核，事务提交后再做机器初审。 */
    @Resource
    private MediaReviewService reviews;
    /** 正文和评论里的屏蔽词。 */
    @Resource
    private SensitiveWordService sensitiveWords;

    /**
     * 有图先待审核，纯文字直接完成。图片在事务提交后做机器初审。
     */
    @Override
    @Transactional
    public MomentView publish(PublishMomentCommand command) {
        String content = MomentTexts.content(command.getContent());
        List<String> objectKeys = MomentTexts.objectKeys(command.getObjectKeys());
        if (content == null && objectKeys.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请填写文字或上传图片");
        }
        UserAccountDO author = requireAccount(command.getUserId());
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
        row.setModified(now);
        moments.insert(row);
        List<Long> reviewIds = bindImages(row.getId(), objectKeys, now);
        if (!reviewIds.isEmpty()) {
            reviews.runMachine(reviewIds);
        }
        // 刚发布时作者不可能已赞。
        return views.viewOf(row, author, images.listByMomentId(row.getId()), false);
    }

    /**
     * 广场只看审核完成、作者仍在且未注销的帖。
     */
    @Override
    public PageResult<MomentView> square(MomentQuery query) {
        // 不按关注或点赞过滤。viewer 用来填 liked 和能否关注。作者已删时不返回空 userId。
        return views.pageSquare(query.getCursor(), query.getSize(), query.getViewerUserId());
    }

    /**
     * 只看关注的人已审完的帖。
     */
    @Override
    public PageResult<MomentView> following(MomentQuery query) {
        return views.pageFollowing(requireViewer(query), query.getCursor(), query.getSize());
    }

    /** 只看和当前用户互相关注的好友动态。 */
    @Override
    public PageResult<MomentView> friends(MomentQuery query) {
        return views.pageFriends(requireViewer(query), query.getCursor(), query.getSize());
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
        UserAccountDO author = accounts.getByUserId(userId);
        if (author == null || AccountStatus.CANCELLED.matches(author.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        // 主页含待审帖。待审和拒绝的图片在视图里换成默认图。
        return views.pageProfile(author.getUserId(), query.getCursor(), query.getSize(), query.getViewerUserId());
    }

    /**
     * 未删除动态才能看详情。
     */
    @Override
    public MomentView get(long id, String viewerUserId) {
        UserMomentDO row = visibleMoment(id, viewerUserId);
        UserAccountDO author = requireAccount(row.getUserId());
        return views.viewOf(row, author, images.listByMomentId(id), views.liked(viewerUserId, id),
                viewerUserId, views.relationOf(viewerUserId, author.getUserId()));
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
        LambdaQueryWrapper<UserMomentDO> wrapper = Wrappers.lambdaQuery();
        if (query.getUserId() != null && !query.getUserId().isBlank()) {
            UserAccountDO author = accounts.getByUserId(query.getUserId().strip());
            if (author == null) {
                // 用户号对不上时返回空页，避免把筛选条件丢掉后查出全站动态。
                int page = PageQuery.page(query.getPage());
                int size = PageQuery.size(query.getSize());
                return new OffsetPage<>(List.of(), 0, page, size);
            }
            wrapper.eq(UserMomentDO::getUserId, author.getUserId());
        }
        if (query.getStatus() != null && !query.getStatus().isBlank()) {
            wrapper.eq(UserMomentDO::getStatus, parseStatus(query.getStatus()).name());
        }
        // 账号已物理删除的帖没有 8 位号可填。已注销仍返回，后台要稽核。
        wrapper.exists("SELECT 1 FROM user_account a WHERE a.user_id = user_moment.user_id")
                .orderByDesc(UserMomentDO::getId);
        return adminViews.pageMoments(wrapper, query.getPage(), query.getSize());
    }

    /**
     * 未删除动态才能点赞。已经赞过不再加计数。
     */
    @Override
    @Transactional
    public void like(long id, String userId) {
        visibleMoment(id, null);
        requireAccount(userId);
        // INSERT IGNORE 撞唯一键时返回 0，重复点赞不算一次新赞。
        if (likes.insertIgnore(id, userId, AppClock.now()) > 0) {
            moments.incrementLikeCount(id, AppClock.now());
        }
    }

    /**
     * 只取消本人的赞。没有赞过不报错。
     */
    @Override
    @Transactional
    public void unlike(long id, String userId) {
        visibleMoment(id, null);
        // 没赞过删除 0 行，计数不动。
        if (likes.deleteByMomentAndUser(id, userId) > 0) {
            moments.decrementLikeCount(id, AppClock.now());
        }
    }

    /**
     * 回复一律挂在一级评论下。点的是某条回复时，parent 改成那条回复所属的一级评论。
     */
    @Override
    @Transactional
    public MomentCommentView addComment(CreateMomentCommentCommand command) {
        String content = sensitiveWords.mask(MomentTexts.comment(command.getContent()));
        UserMomentDO moment = visibleMoment(command.getMomentId(), null);
        UserAccountDO author = requireAccount(command.getUserId());
        MomentCommentSupport.Hang hang = commentSupport.hang(moment.getId(), command.getParentId());
        LocalDateTime now = AppClock.now();
        UserMomentCommentDO row = new UserMomentCommentDO();
        row.setMomentId(moment.getId());
        row.setUserId(author.getUserId());
        row.setContent(content);
        row.setParentId(hang.getParentId());
        row.setReplyToUserId(hang.getReplyToUserId());
        row.setStatus(MomentCommentStatus.NORMAL.name());
        row.setCreated(now);
        row.setModified(now);
        commentMapper.insert(row);
        // 动态上的评论数只统计一级。回复不改这个数字。
        if (hang.getParentId() == null) {
            moments.incrementCommentCount(moment.getId(), 1, now);
        }
        return views.commentView(row, Map.of(author.getUserId(), author), views.replyAccounts(List.of(row)));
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
        // 运营可看已删帖上的评论，用来稽核。
        requireMoment(momentId);
        LambdaQueryWrapper<UserMomentCommentDO> wrapper = Wrappers.lambdaQuery();
        wrapper.eq(UserMomentCommentDO::getMomentId, momentId)
                .exists("SELECT 1 FROM user_account a WHERE a.user_id = user_moment_comment.user_id")
                .orderByDesc(UserMomentCommentDO::getId);
        return adminViews.pageComments(wrapper, page, size);
    }

    /**
     * 评论本人或动态作者可删。删一级评论时一并软删其下回复。
     */
    @Override
    @Transactional
    public void deleteCommentByApp(long commentId, String userId) {
        UserMomentCommentDO comment = requireComment(commentId);
        UserMomentDO moment = requireMoment(comment.getMomentId());
        MomentCommentDeleteRole role;
        // 同为账号删除时用角色区分本人和楼主，运营走另一条接口。
        if (comment.getUserId().equals(userId)) {
            role = MomentCommentDeleteRole.SELF;
        } else if (moment.getUserId().equals(userId)) {
            role = MomentCommentDeleteRole.MOMENT_OWNER;
        } else {
            throw new BizException(ErrorCode.FORBIDDEN, "不能删除这条评论");
        }
        commentSupport.softDelete(comment, userId, role);
    }

    /**
     * 运营删评。删一级评论时一并软删其下回复。
     */
    @Override
    public void deleteCommentByAdmin(long commentId, long adminId) {
        commentSupport.softDelete(requireComment(commentId), String.valueOf(adminId), MomentCommentDeleteRole.ADMIN);
    }

    /**
     * 校验对象键属于动态场景、尚未绑定，然后打开审核。
     */
    private List<Long> bindImages(long momentId, List<String> objectKeys, LocalDateTime now) {
        List<Long> reviewIds = new ArrayList<>();
        int sort = 0;
        for (String objectKey : objectKeys) {
            if (!ImageScene.MOMENT.matches(objectKey)) {
                throw new BizException(ErrorCode.BAD_REQUEST, "图片不正确");
            }
            MediaResourceDO resource = resources.find(ImageScene.MOMENT, objectKey);
            // 必须是当前账号刚上传、尚未绑帖的 MOMENT 资源。已通过或已拒绝的不能再发。
            if (resource == null || !MediaResourceStatus.UPLOADED.matches(resource.getStatus())) {
                throw new BizException(ErrorCode.BAD_REQUEST, "图片不正确");
            }
            if (images.findByResourceId(resource.getId()) != null) {
                throw new BizException(ErrorCode.BAD_REQUEST, "图片已被使用");
            }
            // 动态图不写换图表。审核记录按 resource_id 回写这一张图。
            long reviewId = reviews.open(resource);
            UserMomentImageDO image = new UserMomentImageDO();
            image.setMomentId(momentId);
            image.setResourceId(resource.getId());
            image.setObjectKey(objectKey);
            image.setSort(sort++);
            image.setStatus(MomentImageStatus.PENDING.name());
            image.setCreated(now);
            image.setModified(now);
            images.insert(image);
            reviewIds.add(reviewId);
        }
        return reviewIds;
    }

    /**
     * 软删动态。已经删除时不改。
     */
    private void markMomentDeleted(UserMomentDO row, MomentDeletedByType type, String operatorId) {
        // 已经删除时直接成功，不改删除人和删除时间。
        if (MomentStatus.DELETED.matches(row.getStatus())) {
            return;
        }
        LocalDateTime now = AppClock.now();
        row.setStatus(MomentStatus.DELETED.name());
        row.setDeletedAt(now);
        row.setDeletedByType(type.name());
        row.setDeletedById(operatorId);
        row.setModified(now);
        moments.update(row, Wrappers.<UserMomentDO>lambdaUpdate().eq(UserMomentDO::getId, row.getId()));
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
        UserMomentDO row = moments.selectById(id);
        // 没有这条记录和已删除不同，这里只挡主键不存在。
        if (row == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "动态不存在");
        }
        return row;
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

    /**
     * 仍可使用的账号。已注销按不存在处理。
     */
    private UserAccountDO requireAccount(String userId) {
        UserAccountDO account = accounts.getByUserId(userId);
        // 注销账号仍占用户号，对外按用户不存在。
        if (account == null || AccountStatus.CANCELLED.matches(account.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        return account;
    }

    /**
     * 解析后台筛选的帖级状态。
     */
    private static MomentStatus parseStatus(String raw) {
        try {
            return MomentStatus.valueOf(raw.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            // 后台筛选用固定枚举名，不认识的值不能当没传。
            throw new BizException(ErrorCode.BAD_REQUEST, "动态状态不正确", ex);
        }
    }
}
