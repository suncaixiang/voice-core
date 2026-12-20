package com.voice.room.service.impl;

import com.voice.room.util.RoomNames;
import com.voice.user.util.Nicknames;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.config.service.SensitiveWordService;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.enums.MediaResourceStatus;
import com.voice.user.service.MediaResourceService;
import com.voice.user.util.Introductions;

/**
 * 建房与全量编辑共用的封面、简介和公告校验。
 *
 * @author scx
 */
final class RoomInfoSupport {
    /** 封面上传资源。 */
    private final MediaResourceService resources;
    /** 简介和公告过滤。 */
    private final java.util.function.UnaryOperator<String> mask;

    RoomInfoSupport(MediaResourceService resources, SensitiveWordService sensitiveWords) {
        this.resources = resources;
        this.mask = sensitiveWords.masker();
    }

    /** 编辑时仅允许原样保留的短名，最终资格必须在房间锁内确认。 */
    static String historicalName(String raw) {
        return raw != null && !raw.isBlank() && Nicknames.graphemes(raw) < 4 ? raw : null;
    }

    /** 屏蔽后补足四个可见字符，保证再次编辑仍然合法。 */
    String name(String raw) {
        String masked = mask.apply(RoomNames.require(raw));
        int padding = Math.max(0, 4 - Nicknames.graphemes(masked));
        return stored(masked + "*".repeat(padding), 30);
    }

    /** 组合表情可含多个码点。屏蔽后同时校验可见字符和 MySQL TEXT 的字节上限。 */
    private static String stored(String text, int limit) {
        if (Nicknames.graphemes(text) > limit || text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 65535) {
            throw new BizException(ErrorCode.BAD_REQUEST, "文本过长");
        }
        return text;
    }

    /**
     * 简介可选。空白存空。先按原文限制长度，再替换屏蔽词。
     *
     * @param raw 用户提交的简介
     * @return 可写入的简介
     */
    String introduction(String raw) {
        String introduction = Introductions.limit(raw);
        // 空白简介不送去替换屏蔽词，库里就存空。
        if (introduction == null) {
            return null;
        }
        return stored(mask.apply(introduction), 200);
    }

    /** 公告可清空，按字符数限制，保持表情完整。 */
    String announcement(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String text = raw.strip();
        if (Nicknames.graphemes(text) > 300) {
            throw new BizException(ErrorCode.BAD_REQUEST, "公告最多300个字符");
        }
        return stored(mask.apply(text), 300);
    }

    /**
     * 必须是刚上传、尚未审核的房间封面。
     */
    MediaResourceDO requireUploadedCover(String coverKey) {
        // 头像、动态图和运营图不能当作房间封面。
        if (coverKey == null || !ImageScene.ROOM_COVER.matches(coverKey)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "图片不正确");
        }
        MediaResourceDO resource = resources.find(ImageScene.ROOM_COVER, coverKey);
        // 只有刚上传、还没进审核的图能绑到新房间，已通过或已拒绝的不能复用。
        if (resource == null || !MediaResourceStatus.UPLOADED.matches(resource.getStatus())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "图片不正确");
        }
        return resource;
    }
}
