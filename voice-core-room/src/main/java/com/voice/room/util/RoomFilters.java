package com.voice.room.util;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.Texts;
import com.voice.room.enums.RoomStatus;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.enums.MediaResourceStatus;

import java.util.Locale;

/**
 * 房间查询条件和封面过滤。
 *
 * @author scx
 */
public final class RoomFilters {
    private RoomFilters() {
    }

    /**
     * 空状态表示不筛选。有值时只能是 ACTIVE 或 DISSOLVED。
     *
     * @param status 查询条件
     * @return 可写入 Mapper 的值。不筛选时为空
     */
    public static String statusFilter(String status) {
        // 后台不传状态时含已解散和未解散，不能默认成只查开着的。
        if (status == null || status.isBlank()) {
            return null;
        }
        String value = status.strip().toUpperCase(Locale.ROOT);
        // 只接受枚举里的状态。先归一大小写，避免 ACTIVE 和 active 查出不同结果。
        for (RoomStatus item : RoomStatus.values()) {
            if (item.matches(value)) {
                return item.name();
            }
        }
        // 未知状态筛出来一定是空页，按参数错误拒绝。
        throw new BizException(ErrorCode.BAD_REQUEST, "房间状态不正确");
    }

    /** 首页和发现页使用国家二位代码筛选，空白表示查看全部国家。 */
    public static String countryFilter(String countryCode) {
        String code = blankToNull(countryCode);
        if (code == null) {
            return null;
        }
        // 按房间保存的国家代码查询，缺少国旗或停用展示配置不影响房间归属。
        if (!code.matches("[A-Za-z]{2}")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "国家代码应为两位英文字母");
        }
        return code.toUpperCase(Locale.ROOT);
    }

    /**
     * 空白当成没传。
     *
     * @param value 查询条件
     * @return 去掉首尾空格。空白时为空
     */
    public static String blankToNull(String value) {
        // 查询条件里的空白不能当成一个真实的房主号去等值匹配。
        return Texts.blankToNull(value);
    }

    /**
     * 已通过的封面才给客户端。
     *
     * @param resource 封面资源
     * @return 已通过的对象键。其他情况为空
     */
    public static String passedCover(MediaResourceDO resource) {
        // 只返回通过的原图，其他状态交给组装层选择默认封面。
        if (resource == null || !MediaResourceStatus.PASSED.matches(resource.getStatus())) {
            return null;
        }
        return resource.getObjectKey();
    }

    /**
     * 房间号或用户号不能空。
     *
     * @param value 文本
     */
    public static void requireText(String value) {
        // 房间号和用户号空白时，后面的 strip 或等值查询没有对象。
        if (value == null || value.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST);
        }
    }
}
