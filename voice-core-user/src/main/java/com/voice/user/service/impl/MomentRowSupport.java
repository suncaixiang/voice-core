package com.voice.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.common.api.PageQuery;
import com.voice.config.service.UserSettingService;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dao.UserMomentCommentMapper;
import com.voice.user.dao.UserMomentImageMapper;
import com.voice.user.dao.UserMomentMapper;
import com.voice.user.dataobject.UserMomentCommentDO;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.dataobject.UserMomentImageDO;
import com.voice.user.enums.MomentImageStatus;
import com.voice.user.enums.MomentStatus;
import java.util.Set;
import com.voice.user.model.MomentImageView;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 动态行共用的作者和图片装配。客户端和后台各自再补展示字段。
 *
 * @author scx
 */
@Component
public class MomentRowSupport {
    /** 动态帖。 */
    @Resource
    private UserMomentMapper moments;
    /** 动态图。 */
    @Resource
    private UserMomentImageMapper images;
    /** 评论。 */
    @Resource
    private UserMomentCommentMapper commentMapper;
    /** 用户账号。 */
    @Resource
    private UserAccountMapper accounts;
    /** 待审和拒绝时使用的默认动态图。 */
    @Resource
    private UserSettingService userSettings;

    /**
     * 一页动态行，以及这页用到的作者和图。
     *
     * @author scx
     */
    record MomentRows(List<UserMomentDO> rows, Map<String, UserAccountDO> authors,
                      Map<Long, List<MomentImageView>> images, long total, int page, int size) {
    }

    /**
     * 一页评论行，以及这页用到的评论人和被回复人。
     *
     * @author scx
     */
    record CommentRows(List<UserMomentCommentDO> rows, Map<String, UserAccountDO> people,
                       long total, int page, int size) {
    }

    /**
     * 按条件取一页动态，并配上作者和图。
     */
    MomentRows loadMoments(LambdaQueryWrapper<UserMomentDO> wrapper, Integer page, Integer size) {
        int pageNo = PageQuery.page(page);
        int pageSize = PageQuery.size(size);
        Page<UserMomentDO> result = moments.selectPage(new Page<>(pageNo, pageSize), wrapper);
        return wrap(result.getRecords(), result.getTotal(), pageNo, pageSize, null);
    }

    /**
     * 已经查出的动态行补上作者和图。
     */
    private MomentRows wrap(List<UserMomentDO> rows, long total, int pageNo, int pageSize, String viewer) {
        // 这一页没有动态时不必再查作者和图片。
        if (rows.isEmpty()) {
            return new MomentRows(List.of(), Map.of(), Map.of(), total, pageNo, pageSize);
        }
        List<Long> ids = rows.stream().map(UserMomentDO::getId).toList();
        return new MomentRows(rows, accountsByUserId(rows.stream().map(UserMomentDO::getUserId).toList()),
                groupImages(ids, previews(rows, viewer)), total, pageNo, pageSize);
    }

    /**
     * 游标本页不需要总数和页码。作者和图仍按这一页装配。
     */
    MomentRows wrap(List<UserMomentDO> rows, String viewer) {
        return wrap(rows, 0, 0, rows.size(), viewer);
    }

    /**
     * 游标本页评论补上评论人和被回复人。
     */
    CommentRows wrapComments(List<UserMomentCommentDO> commentRows) {
        // 这一页没有评论时不必再查评论人和被回复人。
        if (commentRows.isEmpty()) {
            return new CommentRows(List.of(), Map.of(), 0, 0, 0);
        }
        return commentRows(commentRows, 0, 0, commentRows.size());
    }

    /**
     * 按条件取一页评论，并配上评论人和被回复人。
     */
    CommentRows loadComments(LambdaQueryWrapper<UserMomentCommentDO> wrapper, Integer page, Integer size) {
        int pageNo = PageQuery.page(page);
        int pageSize = PageQuery.size(size);
        Page<UserMomentCommentDO> result = commentMapper.selectPage(new Page<>(pageNo, pageSize), wrapper);
        List<UserMomentCommentDO> rows = result.getRecords();
        // 这一页没有评论时不必再查评论人和被回复人。
        if (rows.isEmpty()) {
            return new CommentRows(List.of(), Map.of(), result.getTotal(), pageNo, pageSize);
        }
        return commentRows(rows, result.getTotal(), pageNo, pageSize);
    }

    /**
     * 按审核结果选出展示用对象键。
     */
    List<MomentImageView> imageViews(List<UserMomentImageDO> momentImages) {
        return imageViews(momentImages, java.util.Collections.emptySet());
    }

    /** 仅作者的待审帖整组展示原图，已完成的动态逐张按审核结果展示。 */
    List<MomentImageView> imageViews(List<UserMomentImageDO> momentImages, Set<Long> previews) {
        // 没有图片时不查默认图，列表项保持空。
        if (momentImages == null || momentImages.isEmpty()) {
            return List.of();
        }
        // 一批图片仅在首次遇到非通过状态时加载默认图，空配置也只读一次。
        String defaultKey = null;
        boolean loaded = false;
        List<MomentImageView> items = new ArrayList<>(momentImages.size());
        for (UserMomentImageDO image : momentImages) {
            boolean original = previews.contains(image.getMomentId()) || MomentImageStatus.PASSED.matches(image.getStatus());
            if (!loaded && !original) {
                defaultKey = userSettings.defaultImage(ImageScene.MOMENT, null);
                loaded = true;
            }
            MomentImageView item = new MomentImageView();
            item.setSort(image.getSort());
            item.setStatus(image.getStatus());
            item.setObjectKey(original ? image.getObjectKey() : defaultKey);
            items.add(item);
        }
        return items;
    }

    /** 评论人和回复目标共用本页展示资料，避免两次读取同一用户。 */
    private CommentRows commentRows(List<UserMomentCommentDO> rows, long total, int page, int size) {
        List<String> ids = new ArrayList<>(rows.size() * 2);
        for (UserMomentCommentDO row : rows) {
            ids.add(row.getUserId());
            ids.add(row.getReplyToUserId());
        }
        var people = accountsByUserId(ids);
        return new CommentRows(rows, people, total, page, size);
    }

    /**
     * 按 8 位用户号批量取账号。
     */
    Map<String, UserAccountDO> accountsByUserId(List<String> ids) {
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String id : ids) {
            // 空号对不上账号，丢掉以免占 IN 查询。
            if (id != null && !id.isBlank()) {
                unique.add(id);
            }
        }
        // 去重后一个号都没有，不必查库。
        if (unique.isEmpty()) {
            return Map.of();
        }
        Map<String, UserAccountDO> result = new ConcurrentHashMap<>();
        for (UserAccountDO account : accounts.listMomentProfiles(List.copyOf(unique))) {
            // 没有展示号的行无法放进按用户号索引的结果。
            if (account.getUserId() != null) {
                result.put(account.getUserId(), account);
            }
        }
        return result;
    }

    /** 预览权限按动态主键隔离，一页内不能把其他人的图也放行。 */
    static Set<Long> previews(List<UserMomentDO> rows, String viewer) {
        Set<Long> result = new LinkedHashSet<>();
        for (var row : rows) {
            if (viewer != null && viewer.equals(row.getUserId()) && MomentStatus.PENDING.matches(row.getStatus())) {
                result.add(row.getId());
            }
        }
        return result;
    }

    /** 整页只查一次图片。 */
    private Map<Long, List<MomentImageView>> groupImages(List<Long> momentIds, Set<Long> previews) {
        Map<Long, List<MomentImageView>> grouped = new ConcurrentHashMap<>();
        // 一张动态有多张图，按动态主键归堆，组装列表时不用再按帖过滤。
        List<UserMomentImageDO> batch = images.listByMomentIds(momentIds);
        List<MomentImageView> views = imageViews(batch, previews);
        for (int i = 0; i < batch.size(); i++) {
            grouped.computeIfAbsent(batch.get(i).getMomentId(), key -> new ArrayList<>()).add(views.get(i));
        }
        return grouped;
    }

    /**
     * 被回复者 8 位号。一级评论为空。
     */
    static String replyUserId(UserMomentCommentDO row, Map<String, UserAccountDO> replyTo) {
        // 一级评论没有被回复者，不能拿评论人自己去填。
        if (row.getReplyToUserId() == null) {
            return null;
        }
        UserAccountDO target = replyTo.get(row.getReplyToUserId());
        return target == null ? null : target.getUserId();
    }
}
