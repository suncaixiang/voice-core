package com.voice.config.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.config.dataobject.BannerDO;
import com.voice.config.enums.BannerJumpType;
import com.voice.config.enums.BannerPageCode;
import com.voice.config.enums.BannerPlacement;
import com.voice.config.model.command.BannerCommand;
import com.voice.config.service.UsableUserIds;
import com.voice.infrastructure.media.ImageScene;
import com.voice.infrastructure.web.PublicHttps;

import java.time.LocalDateTime;

/**
 * Banner 保存前的字段校验。房间不查是否存在。个人主页拒绝已注销账号。
 *
 * @author scx
 */
public final class BannerRules {
    /** 标题最长字符数。 */
    private static final int TITLE_LIMIT = 64;
    /** 房间号最长字符数。 */
    private static final int ROOM_LIMIT = 32;
    /** 跳转目标最长字符数。 */
    private static final int TARGET_LIMIT = 512;
    /** 用户号位数。 */
    private static final int USER_ID_LENGTH = 8;

    private BannerRules() {
    }

    /**
     * 把请求收成可写入的一行。
     *
     * @param command 请求
     * @param users   8 位用户号是否仍可配置
     * @return 可写入的 Banner
     */
    public static BannerDO normalize(BannerCommand command, UsableUserIds users) {
        BannerDO row = new BannerDO();
        row.setPlacement(BannerPlacement.parse(command.getPlacement()).name());
        row.setTitle(title(command.getTitle()));
        row.setImageKey(image(command.getImageKey()));
        applyJump(row, command, users);
        row.setEnabled(enabled(command.getEnabled()));
        row.setSort(sort(command.getSort()));
        row.setStartAt(command.getStartAt());
        row.setEndAt(end(command.getStartAt(), command.getEndAt()));
        return row;
    }

    /**
     * 编辑时没传图片或跳转目标，就沿用原来的值。
     *
     * @param command 这次提交的字段
     * @param current 库里的当前值
     */
    public static void keepOmitted(BannerCommand command, BannerDO current) {
        // 编辑常常只改标题或排序，没传图就留原图，避免把已上线的图清掉。
        if (blank(command.getImageKey())) {
            command.setImageKey(current.getImageKey());
        }
        // 没传跳转目标就沿用，否则内部页和链接会被收成空。
        if (blank(command.getJumpTarget())) {
            command.setJumpTarget(current.getJumpTarget());
        }
    }

    /**
     * 按打开方式写入页面编码和跳转目标。
     */
    private static void applyJump(BannerDO row, BannerCommand command, UsableUserIds users) {
        BannerJumpType type = BannerJumpType.parse(command.getJumpType());
        // 内部页要页面编码和房间号或用户号；两种 H5 走链接，不能带页面编码。
        if (type == BannerJumpType.INTERNAL) {
            applyInternal(row, command.getPageCode(), command.getJumpTarget(), users);
            return;
        }
        applyLink(row, type, command.getPageCode(), command.getJumpTarget());
    }

    /**
     * 内部页面必须带页面编码。房间只校验房间号，个人主页要确认用户仍可使用。
     */
    private static void applyInternal(BannerDO row, String pageCode, String target, UsableUserIds users) {
        BannerPageCode page = requirePage(pageCode);
        row.setJumpType(BannerJumpType.INTERNAL.name());
        row.setPageCode(page.name());
        // 房间只校验号的形状，不查房间在不在。个人主页要确认用户还没注销。
        if (page == BannerPageCode.ROOM) {
            row.setJumpTarget(room(target));
            return;
        }
        row.setJumpTarget(profile(target, users));
    }

    /**
     * 两种 H5 只接受公网 https，并且不能带页面编码。
     */
    private static void applyLink(BannerDO row, BannerJumpType type, String pageCode, String target) {
        // H5 没有内部页面，带了页面编码会让客户端走错打开方式。
        if (!blank(pageCode)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "这个跳转方式不能填写页面");
        }
        row.setJumpType(type.name());
        row.setPageCode(null);
        row.setJumpTarget(https(target));
    }

    /**
     * 内部跳转必须选择房间或个人主页。
     */
    private static BannerPageCode requirePage(String raw) {
        // 内部跳转没有页面就不知道进房间还是主页。
        if (blank(raw)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请选择内部页面");
        }
        return BannerPageCode.parse(raw);
    }

    /**
     * 标题必填，最长 64。
     */
    private static String title(String value) {
        String text = text(value);
        // 运营位要展示标题，空白不能靠后面的长度检查挡掉。
        if (text.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "标题不能为空");
        }
        // 列长 64，超长不能静默截断，否则客户端和后台看到的标题不一致。
        if (text.length() > TITLE_LIMIT) {
            throw new BizException(ErrorCode.BAD_REQUEST, "标题最长 64 个字符");
        }
        return text;
    }

    /**
     * 图片必须是 Banner 场景的对象键。
     */
    private static String image(String value) {
        // 没有图的 Banner 客户端展示不出来。
        if (blank(value)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请上传 Banner 图");
        }
        String key = value.strip();
        // Banner 图必须是运营后台场景的对象键，别的场景按 Banner 拉不到。
        if (!ImageScene.ADMIN.matches(key)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "Banner 图片不正确");
        }
        return key;
    }

    /**
     * 房间号非空，最长 32。不查房间是否存在。
     */
    private static String room(String value) {
        String text = text(value);
        // 房间号留给客户端自己跳，空号无法打开。
        if (text.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "房间号不能为空");
        }
        // 超长不是房间号，这里仍不查房间是否存在。
        if (text.length() > ROOM_LIMIT) {
            throw new BizException(ErrorCode.BAD_REQUEST, "房间号最长 32 个字符");
        }
        return text;
    }

    /**
     * 个人主页必须是仍可使用的 8 位用户号。已注销由调用方拒绝。
     */
    private static String profile(String value, UsableUserIds users) {
        String text = text(value);
        // 个人主页只接受 8 位数字用户号，别的文本客户端打不开。
        if (!userId(text)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "用户号不正确");
        }
        // 已注销账号的主页不能再配进 Banner。
        if (!users.usable(text)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "用户不存在或已注销");
        }
        return text;
    }

    /**
     * 只接受公网 https。http、内网和云元数据地址都拒绝。
     */
    private static String https(String value) {
        String text = text(value);
        // http、内网和云元数据地址不能做跳转，只放行公网 https。
        if (PublicHttps.parse(text, TARGET_LIMIT, true) == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "跳转地址不正确");
        }
        return text;
    }

    /**
     * 启用状态只能是 0 或 1。
     */
    private static int enabled(Integer value) {
        // 启用只有 0 和 1，缺省或第三态会让上下线对不上。
        if (value == null || (value != 0 && value != 1)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "启用状态不正确");
        }
        return value;
    }

    /**
     * 排序必填。
     */
    private static int sort(Integer value) {
        // 同一位置靠排序决定先后，缺省无法和已有 Banner 比较。
        if (value == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "排序不能为空");
        }
        return value;
    }

    /**
     * 两端都填时，结束时间必须晚于开始时间。
     */
    private static LocalDateTime end(LocalDateTime start, LocalDateTime end) {
        // 结束不晚于开始的区间永远不会展示，保存前拒绝。只填一端时不限制。
        if (start != null && end != null && !end.isAfter(start)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "结束时间必须晚于开始时间");
        }
        return end;
    }

    /**
     * 是否为 8 位数字用户号。
     */
    private static boolean userId(String text) {
        // 用户号固定 8 位，短号和长号都不是账号。
        if (text.length() != USER_ID_LENGTH) {
            return false;
        }
        // 用户号全是数字，字母会和房间号或其他文本混在一起。
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    /**
     * 去掉首尾空白。空值当成空串。
     */
    private static String text(String value) {
        return value == null ? "" : value.strip();
    }

    /**
     * 没有填写，或只有空白。
     */
    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
