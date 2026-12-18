package com.voice.user.service.impl;

import com.voice.user.model.MomentImageView;
import com.voice.common.api.CursorPages;
import com.voice.common.api.PageResult;
import com.voice.common.text.CursorCodec;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.dao.UserMomentCommentMapper;
import com.voice.user.dao.UserMomentLikeMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.dataobject.UserMomentCommentDO;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.dataobject.UserMomentImageDO;
import com.voice.user.model.MomentCommentView;
import com.voice.user.model.MomentView;
import com.voice.user.enums.UserRelationStatus;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 把动态和评论行转成客户端视图，并补上作者、图片、点赞和能否关注。
 *
 * @author scx
 */
@Component
public class MomentViewSupport {
    /** 动态帖。关注动态走专用 SQL。 */
    @Resource
    private UserMomentMapper moments;
    /** 评论。App 评论列表走游标。 */
    @Resource
    private UserMomentCommentMapper comments;
    /** 点赞。 */
    @Resource
    private UserMomentLikeMapper likes;
    /** 动态行和图片。 */
    @Resource
    private MomentRowSupport rows;
    /** 登录者看作者的关系。 */
    @Resource
    private RelationListSupport relations;
    /** 当前登录人，用来判断自己能不能点关注。 */
    @Resource
    private UserAccountMapper accounts;

    /**
     * 广场。作者已注销或账号已删的不返回，避免 userId 空着交给客户端。
     *
     * @param cursor          上一页游标。首页为空
     * @param size            每页条数
     * @param viewerUserId 当前用户。匿名为空
     * @return 当前页
     */
    PageResult<MomentView> pageSquare(String cursor, Integer size, String viewerUserId) {
        int pageSize = CursorPages.size(size);
        CursorCodec.Cursor decoded = CursorPages.decode(cursor);
        // 第一页没有游标，从主键最大的已审完动态开始。
        List<UserMomentDO> fetched = moments.listSquare(CursorPages.id(decoded), CursorPages.fetchSize(pageSize));
        return momentPage(fetched, pageSize, viewerUserId);
    }

    /**
     * 关注的人已审完的动态。
     *
     * @param userId 当前用户
     * @param cursor    上一页游标。首页为空
     * @param size      每页条数
     * @return 当前页
     */
    PageResult<MomentView> pageFollowing(String userId, String cursor, Integer size) {
        int pageSize = CursorPages.size(size);
        CursorCodec.Cursor decoded = CursorPages.decode(cursor);
        // 第一页没有游标，从关注的人最新已审完动态开始。
        List<UserMomentDO> fetched = moments.listFollowing(userId, CursorPages.id(decoded),
                CursorPages.fetchSize(pageSize));
        return momentPage(fetched, pageSize, userId);
    }

    /** 在查询时限定互关关系，按动态游标翻页，避免先分页再筛选导致缺帖。 */
    PageResult<MomentView> pageFriends(String userId, String cursor, Integer size) {
        int pageSize = CursorPages.size(size);
        Long id = CursorPages.id(CursorPages.decode(cursor));
        return momentPage(moments.listFriends(userId, id, CursorPages.fetchSize(pageSize)), pageSize, userId);
    }

    /**
     * 某人未删除的动态，含待审核。
     *
     * @param userId       作者 8 位号
     * @param cursor          上一页游标。首页为空
     * @param size            每页条数
     * @param viewerUserId 当前用户。匿名为空
     * @return 当前页
     */
    PageResult<MomentView> pageProfile(String userId, String cursor, Integer size, String viewerUserId) {
        int pageSize = CursorPages.size(size);
        CursorCodec.Cursor decoded = CursorPages.decode(cursor);
        // 第一页没有游标，从该用户最新未删除动态开始。
        List<UserMomentDO> fetched = moments.listProfile(userId, userId.equals(viewerUserId), CursorPages.id(decoded),
                CursorPages.fetchSize(pageSize));
        return momentPage(fetched, pageSize, viewerUserId);
    }

    /**
     * 未删除评论。已删帖由调用方先拦住。
     *
     * @param momentId 动态主键
     * @param cursor   上一页游标。首页为空
     * @param size     每页条数
     * @return 当前页
     */
    PageResult<MomentCommentView> pageComments(long momentId, String cursor, Integer size) {
        int pageSize = CursorPages.size(size);
        CursorCodec.Cursor decoded = CursorPages.decode(cursor);
        // 第一页没有游标，从这条动态最新未删除评论开始。
        List<UserMomentCommentDO> fetched = comments.listByMoment(momentId, CursorPages.id(decoded),
                CursorPages.fetchSize(pageSize));
        List<UserMomentCommentDO> page = CursorPages.pageRows(fetched, pageSize);
        MomentRowSupport.CommentRows loaded = rows.wrapComments(page);
        List<MomentCommentView> items = new ArrayList<>(loaded.rows().size());
        // 这一页评论已经带好评论人和被回复人，这里只组装视图。
        for (UserMomentCommentDO row : loaded.rows()) {
            items.add(commentView(row, loaded.authors(), loaded.replyTo()));
        }
        return CursorPages.page(fetched.size(), pageSize, page, UserMomentCommentDO::getCreated,
                UserMomentCommentDO::getId, items);
    }

    /**
     * 去掉多取的那一条后组成本页，并配上是否已赞和能否关注。
     */
    private PageResult<MomentView> momentPage(List<UserMomentDO> fetched, int pageSize, String viewerUserId) {
        List<UserMomentDO> page = CursorPages.pageRows(fetched, pageSize);
        List<MomentView> items = toClient(rows.wrap(page), viewerUserId);
        // 游标取裁过的本页最后一条，不要用多取的那一条。
        return CursorPages.page(fetched.size(), pageSize, page, UserMomentDO::getCreated, UserMomentDO::getId, items);
    }

    /**
     * 把一页动态配上是否已赞和能否关注。作者不在或已注销的行丢掉，不把空 userId 交给客户端。
     */
    private List<MomentView> toClient(MomentRowSupport.MomentRows loaded, String viewerUserId) {
        List<UserMomentDO> momentRows = loaded.rows();
        List<Long> ids = momentRows.stream().map(UserMomentDO::getId).toList();
        // 只问当前用户对本页这些 id 赞过没有，不拉他的全部点赞，也不拉每条的点赞用户。
        Set<Long> likedIds = likedIds(viewerUserId, ids);
        Map<String, UserRelationStatus> statuses = relationsOf(viewerUserId, loaded.authors().keySet());
        String viewerStatus = viewerStatus(viewerUserId);
        List<MomentView> items = new ArrayList<>(momentRows.size());
        for (UserMomentDO row : momentRows) {
            UserAccountDO author = loaded.authors().get(row.getUserId());
            if (!visibleAuthor(author)) {
                continue;
            }
            items.add(viewOf(row, author, loaded.images().getOrDefault(row.getId(), List.of()),
                    likedIds.contains(row.getId()), viewerUserId, viewerStatus, relationOf(author, statuses)));
        }
        return items;
    }

    /**
     * 刚发布时作者不可能已赞，也不能关注自己。
     */
    MomentView viewOf(UserMomentDO row, UserAccountDO author, List<UserMomentImageDO> momentImages, boolean liked) {
        String viewerId = author == null ? null : author.getUserId();
        return viewOf(row, author, rows.imageViews(momentImages), liked, viewerId, author == null ? null : author.getStatus(),
                UserRelationStatus.NONE);
    }

    /**
     * 详情带当前登录人状态，资料未完成时不能关注。
     */
    MomentView viewOf(UserMomentDO row, UserAccountDO author, List<UserMomentImageDO> momentImages, boolean liked,
                      String viewerUserId, UserRelationStatus relation) {
        return viewOf(row, author, rows.imageViews(momentImages), liked, viewerUserId, viewerStatus(viewerUserId), relation);
    }

    /**
     * 组装一条动态。待审和拒绝位已经换成默认动态图对象键。带上能否关注作者。
     *
     * @param row             动态
     * @param author          作者
     * @param momentImages    图片
     * @param liked           当前用户是否已赞
     * @param viewerUserId 当前用户。匿名为空
     * @param viewerStatus    当前用户账号状态。匿名为空
     * @param relation        登录者看作者的关系
     * @return 视图
     */
    MomentView viewOf(UserMomentDO row, UserAccountDO author, List<MomentImageView> momentImages, boolean liked,
                      String viewerUserId, String viewerStatus, UserRelationStatus relation) {
        MomentView view = row.clone(MomentView.class);
        // 作者缺失时不填用户号，避免客户端把空号当成一个用户。
        view.setUserId(author == null ? null : author.getUserId());
        if (author != null) {
            view.setNickname(author.getNickname());
            view.setAvatarKey(author.getAvatarKey());
        }
        view.setImages(momentImages);
        view.setLiked(liked);
        view.setFollowable(followable(viewerUserId, viewerStatus, author, relation));
        return view;
    }

    /**
     * 广场和关注流给客户端看的作者。账号已删或已注销都不返回。
     */
    static boolean visibleAuthor(UserAccountDO author) {
        return author != null && !AccountStatus.CANCELLED.matches(author.getStatus());
    }

    /**
     * 未登录默认可关注。自己、已关注、已是好友、对方或自己不是正常账号时不能再点关注。
     */
    static boolean followable(String viewerUserId, UserAccountDO author, UserRelationStatus relation) {
        String viewerStatus = viewerUserId == null ? null : AccountStatus.NORMAL.name();
        return followable(viewerUserId, viewerStatus, author, relation);
    }

    /**
     * 双方都必须是正常账号才能点关注。
     */
    static boolean followable(String viewerUserId, String viewerStatus, UserAccountDO author,
                              UserRelationStatus relation) {
        // 作者不在时没有可关注的人。
        if (author == null || author.getId() == null) {
            return false;
        }
        // 广场允许匿名查看，正常作者仍展示按钮，点击后由客户端引导登录。
        if (viewerUserId == null) {
            return AccountStatus.NORMAL.matches(author.getStatus());
        }
        return RelationListSupport.followable(viewerUserId, viewerStatus, author, relation);
    }

    /**
     * 当前登录人状态。没有账号时不能关注。
     */
    private String viewerStatus(String viewerUserId) {
        // 未登录没有账号状态，关注按钮按可点展示。
        if (viewerUserId == null) {
            return null;
        }
        UserAccountDO viewer = accounts.getByUserId(viewerUserId);
        return viewer == null ? null : viewer.getStatus();
    }

    /**
     * 组装一条评论。被回复者用 8 位用户号。
     *
     * @param row     评论
     * @param authors 评论人
     * @param replyTo 被回复用户
     * @return 视图
     */
    MomentCommentView commentView(UserMomentCommentDO row, Map<String, UserAccountDO> authors,
                                  Map<String, UserAccountDO> replyTo) {
        MomentCommentView view = row.clone(MomentCommentView.class);
        UserAccountDO author = authors.get(row.getUserId());
        view.setUserId(author == null ? null : author.getUserId());
        if (author != null) {
            view.setNickname(author.getNickname());
            view.setAvatarKey(author.getAvatarKey());
        }
        // 复制后重新解析目标，已注销或不存在的用户不能继续出现在回复中。
        view.setReplyToUserId(MomentRowSupport.replyUserId(row, replyTo));
        return view;
    }

    /**
     * 当前用户是否赞过这一条。
     *
     * @param viewerUserId 当前用户。匿名为空
     * @param momentId        动态主键
     * @return 已赞为 true
     */
    boolean liked(String viewerUserId, long momentId) {
        return !likedIds(viewerUserId, List.of(momentId)).isEmpty();
    }

    /**
     * 被回复用户。一级评论没有这个人。
     *
     * @param rows 评论
     * @return 8 位用户号到账号
     */
    Map<String, UserAccountDO> replyAccounts(List<UserMomentCommentDO> commentRows) {
        return rows.replyAccounts(commentRows);
    }

    /**
     * 登录者看这一页作者的关系。未登录不查关注表。
     */
    Map<String, UserRelationStatus> relationsOf(String viewerUserId, Collection<String> authorIds) {
        // 未登录或这一页没有作者时不查关注表。
        if (viewerUserId == null || authorIds == null || authorIds.isEmpty()) {
            return Map.of();
        }
        return relations.relations(viewerUserId, authorIds);
    }

    /**
     * 登录者看这一位作者的关系。
     */
    UserRelationStatus relationOf(String viewerUserId, String authorId) {
        // 未登录或作者号缺失按无关系，不能把空号拿去查边。
        if (viewerUserId == null || authorId == null) {
            return UserRelationStatus.NONE;
        }
        return relationsOf(viewerUserId, List.of(authorId)).getOrDefault(authorId, UserRelationStatus.NONE);
    }

    private static UserRelationStatus relationOf(UserAccountDO author, Map<String, UserRelationStatus> statuses) {
        // 作者缺失时没有关系可展示，按无关系，关注按钮另有判断。
        if (author == null || author.getUserId() == null) {
            return UserRelationStatus.NONE;
        }
        return statuses.getOrDefault(author.getUserId(), UserRelationStatus.NONE);
    }

    /**
     * 当前用户已经点赞的动态。未登录时为空。
     */
    private Set<Long> likedIds(String viewerUserId, List<Long> momentIds) {
        if (viewerUserId == null || momentIds.isEmpty()) {
            // 未登录不查点赞表，列表里 liked 全是 false。
            return Set.of();
        }
        return Set.copyOf(likes.listLikedMomentIds(viewerUserId, momentIds));
    }
}
