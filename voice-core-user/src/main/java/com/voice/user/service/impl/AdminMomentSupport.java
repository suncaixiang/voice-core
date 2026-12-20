package com.voice.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.voice.common.api.OffsetPage;
import com.voice.common.api.PageQuery;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserMomentCommentDO;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.enums.MomentStatus;
import com.voice.user.model.AdminMomentCommentView;
import com.voice.user.model.AdminMomentQuery;
import com.voice.user.model.AdminMomentView;
import com.voice.user.model.MomentImageView;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 运营后台动态和评论视图。不复用客户端的关注、点赞和头像。
 *
 * @author scx
 */
@Component
public class AdminMomentSupport {
    /** 按作者过滤后台动态。 */
    @Resource
    private UserAccountMapper accounts;
    /** 动态行和图片。 */
    @Resource
    private MomentRowSupport rows;

    /**
     * 按条件分页动态。含已删除。作者账号已不存在的不返回。
     *
     * @param wrapper 过滤条件
     * @param page    页码
     * @param size    每页条数
     * @return 当前页
     */
    OffsetPage<AdminMomentView> pageMoments(LambdaQueryWrapper<UserMomentDO> wrapper, Integer page, Integer size) {
        MomentRowSupport.MomentRows loaded = rows.loadMoments(wrapper, page, size);
        List<AdminMomentView> items = new ArrayList<>(loaded.rows().size());
        for (UserMomentDO row : loaded.rows()) {
            UserAccountDO author = loaded.authors().get(row.getUserId());
            // 作者账号已经不在时不返回，避免后台列表出现空的用户号。
            if (author == null) {
                continue;
            }
            items.add(viewOf(row, author, loaded.images().getOrDefault(row.getId(), List.of())));
        }
        return new OffsetPage<>(items, loaded.total(), loaded.page(), loaded.size());
    }

    /**
     * 按条件分页评论。可含已删除。评论人账号已不存在的不返回。
     *
     * @param wrapper 过滤条件
     * @param page    页码
     * @param size    每页条数
     * @return 当前页
     */
    OffsetPage<AdminMomentCommentView> pageComments(LambdaQueryWrapper<UserMomentCommentDO> wrapper, Integer page,
                                                    Integer size) {
        MomentRowSupport.CommentRows loaded = rows.loadComments(wrapper, page, size);
        List<AdminMomentCommentView> items = new ArrayList<>(loaded.rows().size());
        for (UserMomentCommentDO row : loaded.rows()) {
            // 评论人账号已经不在时不返回，和动态列表同一口径。
            if (loaded.people().get(row.getUserId()) == null) {
                continue;
            }
            items.add(commentView(row, loaded.people()));
        }
        return new OffsetPage<>(items, loaded.total(), loaded.page(), loaded.size());
    }

    /**
     * 只带动态本身。不查点赞表和关注表。
     */
    AdminMomentView viewOf(UserMomentDO row, UserAccountDO author, List<MomentImageView> momentImages) {
        AdminMomentView view = row.clone(AdminMomentView.class);
        // 作者缺失时覆盖复制的原始用户号，避免显示失效账号。
        view.setUserId(author == null ? null : author.getUserId());
        if (author != null) {
            view.setNickname(author.getNickname());
        }
        view.setImages(momentImages);
        return view;
    }

    /**
     * 组装一条运营评论。不带头像。
     */
    static AdminMomentCommentView commentView(UserMomentCommentDO row, Map<String, UserAccountDO> authors) {
        AdminMomentCommentView view = row.clone(AdminMomentCommentView.class);
        UserAccountDO author = authors.get(row.getUserId());
        // 评论人缺失时不填用户号，避免后台把空号展示成一个用户。
        view.setUserId(author == null ? null : author.getUserId());
        if (author != null) {
            view.setNickname(author.getNickname());
        }
        view.setReplyToUserId(MomentRowSupport.replyUserId(row, authors));
        return view;
    }

    /**
     * 后台可按用户号和状态筛选，含已删除。作者账号已不存在的不返回，避免 userId 为空。
     */
    OffsetPage<AdminMomentView> adminPage(AdminMomentQuery query) {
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
        return pageMoments(wrapper, query.getPage(), query.getSize());
    }

    /**
     * 运营列表含已删除评论。动态必须存在。不复用客户端评论视图。
     */
    OffsetPage<AdminMomentCommentView> adminComments(long momentId, Integer page, Integer size) {
        // 运营可看已删帖上的评论，用来稽核。
        LambdaQueryWrapper<UserMomentCommentDO> wrapper = Wrappers.lambdaQuery();
        wrapper.eq(UserMomentCommentDO::getMomentId, momentId)
                .exists("SELECT 1 FROM user_account a WHERE a.user_id = user_moment_comment.user_id")
                .orderByDesc(UserMomentCommentDO::getId);
        return pageComments(wrapper, page, size);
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
