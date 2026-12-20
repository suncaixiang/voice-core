package com.voice.user.service.impl;

import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserMomentCommentDO;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.UserRelationStatus;
import com.voice.user.model.MomentCommentView;
import com.voice.user.model.MomentImageView;
import com.voice.user.model.MomentView;

import java.util.List;
import java.util.Map;

/**
 * 使用已加载的动态、作者及互动状态装配 App 展示结果，不访问存储。
 *
 * @author scx
 */
final class MomentViewAssembler {
    private MomentViewAssembler() {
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
    static MomentView viewOf(UserMomentDO row, UserAccountDO author, List<MomentImageView> momentImages, boolean liked,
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
     * 组装一条评论。被回复者用 8 位用户号。
     *
     * @param row     评论
     * @param authors 评论人
     * @return 视图
     */
    static MomentCommentView commentView(UserMomentCommentDO row, Map<String, UserAccountDO> authors) {
        MomentCommentView view = row.clone(MomentCommentView.class);
        UserAccountDO author = authors.get(row.getUserId());
        view.setUserId(author == null ? null : author.getUserId());
        if (author != null) {
            view.setNickname(author.getNickname());
            view.setAvatarKey(author.getAvatarKey());
        }
        // 复制后重新解析目标，已注销或不存在的用户不能继续出现在回复中。
        view.setReplyToUserId(MomentRowSupport.replyUserId(row, authors));
        return view;
    }
}
