package com.voice.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.voice.common.api.OffsetPage;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserMomentCommentDO;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.dataobject.UserMomentImageDO;
import com.voice.user.model.AdminMomentCommentView;
import com.voice.user.model.AdminMomentView;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 运营后台动态和评论视图。不复用客户端的关注、点赞和头像。
 *
 * @author scx
 */
@Component
public class AdminMomentSupport {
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
            if (loaded.authors().get(row.getUserId()) == null) {
                continue;
            }
            items.add(commentView(row, loaded.authors(), loaded.replyTo()));
        }
        return new OffsetPage<>(items, loaded.total(), loaded.page(), loaded.size());
    }

    /**
     * 只带动态本身。不查点赞表和关注表。
     */
    AdminMomentView viewOf(UserMomentDO row, UserAccountDO author, List<UserMomentImageDO> momentImages) {
        AdminMomentView view = row.clone(AdminMomentView.class);
        // 作者缺失时覆盖复制的原始用户号，避免显示失效账号。
        view.setUserId(author == null ? null : author.getUserId());
        if (author != null) {
            view.setNickname(author.getNickname());
        }
        view.setImages(rows.imageViews(momentImages));
        return view;
    }

    /**
     * 组装一条运营评论。不带头像。
     */
    static AdminMomentCommentView commentView(UserMomentCommentDO row, Map<String, UserAccountDO> authors,
                                              Map<String, UserAccountDO> replyTo) {
        AdminMomentCommentView view = row.clone(AdminMomentCommentView.class);
        UserAccountDO author = authors.get(row.getUserId());
        // 评论人缺失时不填用户号，避免后台把空号展示成一个用户。
        view.setUserId(author == null ? null : author.getUserId());
        if (author != null) {
            view.setNickname(author.getNickname());
        }
        view.setReplyToUserId(MomentRowSupport.replyUserId(row, replyTo));
        return view;
    }
}
