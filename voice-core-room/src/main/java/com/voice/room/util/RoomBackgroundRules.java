package com.voice.room.util;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dataobject.RoomBackgroundDO;
import com.voice.room.model.command.RoomBackgroundCommand;

/**
 * 房间背景图库保存前的字段校验。
 *
 * @author scx
 */
public final class RoomBackgroundRules {
    /** 名称最长字符数。 */
    private static final int NAME_LIMIT = 64;

    private RoomBackgroundRules() {
    }

    /**
     * 把请求收成可写入的一行。对象键由调用方先核过。
     *
     * @param command 请求
     * @return 可写入的图库
     */
    public static RoomBackgroundDO normalize(RoomBackgroundCommand command) {
        // 没有字段就不能拼出可写入的一行。
        if (command == null) {
            throw new BizException(ErrorCode.BAD_REQUEST);
        }
        RoomBackgroundDO row = new RoomBackgroundDO();
        row.setName(name(command.getName()));
        row.setObjectKey(objectKey(command.getObjectKey()));
        row.setEnabled(enabled(command.getEnabled()));
        row.setSort(sort(command.getSort()));
        return row;
    }

    /**
     * 编辑时没传对象键，就沿用原来的值。
     *
     * @param command 这次提交
     * @param current 库里的当前值
     */
    public static void keepOmitted(RoomBackgroundCommand command, RoomBackgroundDO current) {
        // 编辑没传新图时必须留住原对象键，否则会把图清空。
        if (command.getObjectKey() == null || command.getObjectKey().isBlank()) {
            command.setObjectKey(current.getObjectKey());
        }
    }

    /**
     * 名称去首尾空格，不能空，不能超过 64。
     */
    private static String name(String raw) {
        // 图库要给人看名称，空名称无法在后台辨认。
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请填写名称");
        }
        String name = raw.strip();
        // 列长 64，超长不能静默截断。
        if (name.length() > NAME_LIMIT) {
            throw new BizException(ErrorCode.BAD_REQUEST, "名称过长");
        }
        return name;
    }

    /**
     * 对象键不能空。是否为运营图由调用方再核。
     */
    private static String objectKey(String raw) {
        // 没有对象键的背景客户端展示不出来。
        if (raw == null || raw.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请上传背景图");
        }
        return raw.strip();
    }

    /**
     * 只能是 0 或 1。
     */
    private static int enabled(Integer enabled) {
        // 启用只有开关两态，缺省或第三态会让列表筛选对不上。
        if (enabled == null || (enabled != 0 && enabled != 1)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "启用状态不正确");
        }
        return enabled;
    }

    /**
     * 排序缺省 0。
     */
    private static int sort(Integer sort) {
        // 排序可省略，不传就和已有的 0 排在一起，避免空值打乱顺序。
        return sort == null ? 0 : sort;
    }
}
