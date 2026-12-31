package com.voice.user.service;

import com.voice.common.api.OffsetPage;
import com.voice.common.api.PageResult;
import com.voice.user.model.AdminMomentCommentView;
import com.voice.user.model.AdminMomentQuery;
import com.voice.user.model.AdminMomentView;
import com.voice.user.model.MomentCommentView;
import com.voice.user.model.MomentLikeView;
import com.voice.user.model.MomentQuery;
import com.voice.user.model.MomentView;
import com.voice.user.model.command.CreateMomentCommentCommand;
import com.voice.user.model.command.PublishMomentCommand;

/**
 * 动态发布、列表、点赞和评论。审核收口在 {@link MomentImageReviewService}。
 *
 * @author scx
 */
public interface MomentService {
    /**
     * 发布一条动态。有图为待审核，纯文字直接审核完成。
     *
     * @param command 作者、正文和对象键
     */
    void publish(PublishMomentCommand command);

    /**
     * 广场。只返回审核完成、作者仍在且未注销的动态。
     *
     * @param query 游标、条数和当前用户
     * @return 当前页
     */
    PageResult<MomentView> square(MomentQuery query);

    /**
     * 关注的人已审核完成、且作者未注销的动态。
     *
     * @param query 游标、条数和当前用户
     * @return 当前页
     */
    PageResult<MomentView> following(MomentQuery query);

    /** 当前登录用户与作者互相关注时可见的已完成动态。 */
    PageResult<MomentView> friends(MomentQuery query);

    /**
     * 个人主页。返回该用户未删除的动态，仅本人含上传中。
     *
     * @param userId 8 位用户号
     * @param query  游标、条数和当前用户
     * @return 当前页
     */
    PageResult<MomentView> profile(String userId, MomentQuery query);

    /**
     * 未删除动态的详情。
     *
     * @param id              动态主键
     * @param viewerUserId 当前用户。匿名为空
     * @return 动态
     */
    MomentView get(long id, String viewerUserId, String viewerStatus);

    /**
     * 作者软删自己的动态。
     *
     * @param id        动态主键
     * @param userId 当前用户
     */
    void deleteByAuthor(long id, String userId);

    /**
     * 运营软删动态。
     *
     * @param id      动态主键
     * @param adminId 后台账号主键
     */
    void deleteByAdmin(long id, long adminId);

    /**
     * 运营后台动态列表。含已删除。不含关注、点赞、评论数和头像。
     *
     * @param query 用户号、状态和页码
     * @return 当前页
     */
    OffsetPage<AdminMomentView> adminPage(AdminMomentQuery query);

    /**
     * 点赞。已赞则成功且不重复计数。
     *
     * @param id        动态主键
     * @param userId 当前用户
     */
    void like(long id, String userId);

    /**
     * 取消本人点赞。未赞则成功。
     *
     * @param id        动态主键
     * @param userId 当前用户
     */
    void unlike(long id, String userId);

    /** 查询已发布动态的点赞用户，最近点赞的排在前面。 */
    PageResult<MomentLikeView> likes(long momentId, String cursor, Integer size);

    /**
     * 发表评论或回复。回复统一挂在一级评论下，每条评论和回复均计入动态评论总数。
     *
     * @param command 评论人、动态、正文和被回复的评论
     */
    void addComment(CreateMomentCommentCommand command);

    /**
     * App 评论列表。只返回未删除评论。已删帖拒绝。
     *
     * @param momentId 动态主键
     * @param cursor   上一页游标。首页为空
     * @param size     每页条数
     * @return 当前页
     */
    PageResult<MomentCommentView> comments(long momentId, String cursor, Integer size);

    /**
     * 运营评论列表。可含已删除。不含头像。
     *
     * @param momentId 动态主键
     * @param page     页码
     * @param size     每页条数
     * @return 当前页
     */
    OffsetPage<AdminMomentCommentView> adminComments(long momentId, Integer page, Integer size);

    /**
     * 评论本人或动态作者软删评论。删一级评论时一并软删其下回复。
     *
     * @param commentId 评论主键
     * @param userId 当前用户
     */
    void deleteCommentByApp(long commentId, String userId);

    /**
     * 运营软删评论。删一级评论时一并软删其下回复。
     *
     * @param commentId 评论主键
     * @param adminId   后台账号主键
     */
    void deleteCommentByAdmin(long commentId, long adminId);
}
