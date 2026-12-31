package com.voice.user.service.impl;

import com.voice.common.api.CursorPages;
import com.voice.common.api.PageResult;
import com.voice.common.text.CursorCodec;
import com.voice.user.dao.UserMomentCommentMapper;
import com.voice.user.dao.UserMomentLikeMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserMomentCommentDO;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.dataobject.UserMomentImageDO;
import com.voice.user.enums.UserRelationStatus;
import com.voice.user.model.MomentCommentView;
import com.voice.user.model.MomentLikeView;
import com.voice.user.model.MomentView;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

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

    /**
     * 广场。作者已注销或账号已删的不返回，避免 userId 空着交给客户端。
     *
     * @param cursor          上一页游标。首页为空
     * @param size            每页条数
     * @param viewerUserId 当前用户。匿名为空
     * @return 当前页
     */
    PageResult<MomentView> pageSquare(String cursor, Integer size, String viewerUserId, String viewerStatus) {
        int pageSize = CursorPages.size(size);
        CursorCodec.Cursor decoded = CursorPages.decode(cursor);
        // 第一页没有游标，从主键最大的已审完动态开始。
        List<UserMomentDO> fetched = moments.listSquare(CursorPages.id(decoded), CursorPages.fetchSize(pageSize));
        return momentPage(fetched, pageSize, viewerUserId, viewerStatus);
    }

    /**
     * 关注的人已审完的动态。
     *
     * @param userId 当前用户
     * @param cursor    上一页游标。首页为空
     * @param size      每页条数
     * @return 当前页
     */
    PageResult<MomentView> pageFollowing(String userId, String cursor, Integer size, String viewerStatus) {
        int pageSize = CursorPages.size(size);
        CursorCodec.Cursor decoded = CursorPages.decode(cursor);
        // 第一页没有游标，从关注的人最新已审完动态开始。
        List<UserMomentDO> fetched = moments.listFollowing(userId, CursorPages.id(decoded),
                CursorPages.fetchSize(pageSize));
        return momentPage(fetched, pageSize, userId, viewerStatus);
    }

    /** 在查询时限定互关关系，按动态游标翻页，避免先分页再筛选导致缺帖。 */
    PageResult<MomentView> pageFriends(String userId, String cursor, Integer size, String viewerStatus) {
        int pageSize = CursorPages.size(size);
        Long id = CursorPages.id(CursorPages.decode(cursor));
        var fetched = moments.listFriends(userId, id, CursorPages.fetchSize(pageSize));
        var page = CursorPages.pageRows(fetched, pageSize);
        // 名单已在查询时确定，好友动态无需再查两向关注来判断关注按钮。
        var items = toClient(rows.wrap(page, userId), userId, viewerStatus, author -> UserRelationStatus.FRIEND);
        return CursorPages.page(fetched.size(), pageSize, page, UserMomentDO::getCreated, UserMomentDO::getId, items);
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
    PageResult<MomentView> pageProfile(String userId, String cursor, Integer size, String viewerUserId, String viewerStatus) {
        int pageSize = CursorPages.size(size);
        CursorCodec.Cursor decoded = CursorPages.decode(cursor);
        // 第一页没有游标，从该用户最新未删除动态开始。
        List<UserMomentDO> fetched = moments.listProfile(userId, userId.equals(viewerUserId), CursorPages.id(decoded),
                CursorPages.fetchSize(pageSize));
        return momentPage(fetched, pageSize, viewerUserId, viewerStatus);
    }

    /** 点赞名单使用点赞记录主键翻页，同一秒内的多次点赞也有稳定顺序。 */
    PageResult<MomentLikeView> pageLikes(long momentId, String cursor, Integer size) {
        int pageSize = CursorPages.size(size);
        Long id = CursorPages.id(CursorPages.decode(cursor));
        var fetched = likes.listByMoment(momentId, id, CursorPages.fetchSize(pageSize));
        // 多取的一条只用于判断是否还有下一页，不参与本页头像展示和游标生成。
        var page = CursorPages.pageRows(fetched, pageSize);
        return CursorPages.page(fetched.size(), pageSize, page, MomentLikeView::likedAt, MomentLikeView::id, page);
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
            items.add(MomentViewAssembler.commentView(row, loaded.people()));
        }
        return CursorPages.page(fetched.size(), pageSize, page, UserMomentCommentDO::getCreated,
                UserMomentCommentDO::getId, items);
    }

    /**
     * 去掉多取的那一条后组成本页，并配上是否已赞和能否关注。
     */
    private PageResult<MomentView> momentPage(List<UserMomentDO> fetched, int pageSize, String viewerUserId, String viewerStatus) {
        List<UserMomentDO> page = CursorPages.pageRows(fetched, pageSize);
        var loaded = rows.wrap(page, viewerUserId);
        var statuses = relationsOf(viewerUserId, loaded.authors().keySet());
        var items = toClient(loaded, viewerUserId, viewerStatus, author -> relationOf(author, statuses));
        // 游标取裁过的本页最后一条，不要用多取的那一条。
        return CursorPages.page(fetched.size(), pageSize, page, UserMomentDO::getCreated, UserMomentDO::getId, items);
    }

    /**
     * 把一页动态配上是否已赞和能否关注。作者不在或已注销的行丢掉，不把空 userId 交给客户端。
     */
    private List<MomentView> toClient(MomentRowSupport.MomentRows loaded, String viewerUserId, String viewerStatus,
                                      Function<UserAccountDO, UserRelationStatus> relation) {
        List<UserMomentDO> momentRows = loaded.rows();
        List<Long> ids = momentRows.stream().map(UserMomentDO::getId).toList();
        // 只问当前用户对本页这些 id 赞过没有，不拉他的全部点赞，也不拉每条的点赞用户。
        Set<Long> likedIds = likedIds(viewerUserId, ids);
        List<MomentView> items = new ArrayList<>(momentRows.size());
        for (UserMomentDO row : momentRows) {
            UserAccountDO author = loaded.authors().get(row.getUserId());
            if (!MomentViewAssembler.visibleAuthor(author)) {
                continue;
            }
            items.add(MomentViewAssembler.viewOf(row, author, loaded.images().getOrDefault(row.getId(), List.of()),
                    likedIds.contains(row.getId()), viewerUserId, viewerStatus, relation.apply(author)));
        }
        return items;
    }

    /**
     * 详情带当前登录人状态，资料未完成时不能关注。
     */
    MomentView detailView(UserMomentDO row, UserAccountDO author, List<UserMomentImageDO> momentImages, boolean liked,
                      String viewerUserId, String viewerStatus, UserRelationStatus relation) {
        return MomentViewAssembler.viewOf(row, author, rows.imageViews(momentImages,
                MomentRowSupport.previews(List.of(row), viewerUserId)), liked, viewerUserId, viewerStatus, relation);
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
