package com.voice.infrastructure.media;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;

import java.util.Locale;

/**
 * 媒体资源场景。同一个桶按场景分目录，反馈和举报目录允许混合上传图片和视频。
 *
 * @author scx
 */
public enum ImageScene {
    /** 头像。 */
    AVATAR("avatar", true),
    /** 背景图。 */
    BACKGROUND("background", true),
    /** 动态图。 */
    MOMENT("moment", true),
    /** 房间封面。 */
    ROOM_COVER("room-cover", true),
    /** 运营后台图。旗帜、Banner、默认图都用这个，不审核。 */
    ADMIN("admin", false),
    /** 已登录账号的反馈图片和视频，不参与审核。 */
    FEEDBACK("feedback", false),
    /** 登录与注册问题附件，独立目录避免与其他反馈混用。 */
    LOGIN_FEEDBACK("feedback/login", false),
    /** 举报截图、录屏和被举报的消息图片仅供取证，全部免审。 */
    REPORT("report", false);

    /** 该场景在桶中的目录名。 */
    private final String directory;
    /** 提交对应业务时是否需要创建审核单。 */
    private final boolean needsReview;

    ImageScene(String directory, boolean needsReview) {
        this.directory = directory;
        this.needsReview = needsReview;
    }

    /**
     * 该场景在桶中的目录名。
     *
     * @return 目录名
     */
    public String directory() {
        return directory;
    }

    /** 反馈和举报允许上传视频，提交时按各自场景校验。 */
    public boolean supportsVideo() {
        return this == FEEDBACK || this == LOGIN_FEEDBACK || this == REPORT;
    }

    /** 是否需要在业务提交时审核资源。 */
    public boolean needsReview() {
        return needsReview;
    }

    /**
     * 是否为本场景生成的对象键。
     *
     * @param objectKey 对象键
     * @return 格式匹配时为 true
     */
    public boolean matches(String objectKey) {
        return objectKey != null && objectKey.matches(directory + "/\\d{8}/[0-9a-f]{32}\\.[a-z0-9]{2,4}");
    }

    /**
     * 按名称解析场景，不区分大小写。
     *
     * @param raw 场景名
     * @return 场景
     */
    public static ImageScene parse(String raw) {
        // 空场景不能默认成头像，否则运营图会进审核目录。
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "图片场景不正确");
        }
        try {
            return valueOf(raw.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            // 名称对不上枚举时按参数错误拒绝，不把未知目录写进对象键。
            throw new BizException(ErrorCode.BAD_REQUEST, "图片场景不正确");
        }
    }
}
