package com.voice.user.enums;

/**
 * 完善资料的结果。资料会先保存，未满 18 岁和名额已满由接口再返回错误。
 *
 * @author scx
 */
public enum ProfileOutcome {
    /** 资料已完成。 */
    DONE,
    /** 未满 18 岁，资料保持未完成。 */
    UNDERAGE,
    /** 当前设备注册名额已满。 */
    DEVICE_LIMIT,
    /** 当前 IP 注册名额已满。 */
    IP_LIMIT
}
