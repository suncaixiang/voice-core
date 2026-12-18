package com.voice.room.model.command;

import lombok.Data;

/**
 * 新增或修改房间背景图库。修改时对象键为空表示保留原来的图。
 *
 * @author scx
 */
@Data
public class RoomBackgroundCommand {
    /** 名称。 */
    private String name;
    /** 运营图对象键。新增必填。 */
    private String objectKey;
    /** 1 启用，0 停用。 */
    private Integer enabled;
    /** 排序，小的在前。 */
    private Integer sort;
}
