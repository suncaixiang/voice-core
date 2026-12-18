package com.voice.user.enums;

/**
 * 动态单张图的审核状态。待审和拒绝时展示默认动态图。
 *
 * @author scx
 */
public enum MomentImageStatus {
    /** 尚无生效结论。 */
    PENDING,
    /** 审核通过，展示原图。 */
    PASSED,
    /** 审核拒绝，展示默认动态图。 */
    REJECTED;

    /**
     * Mapper 注解要用编译期常量，取值与 {@link #PENDING} 的名字相同。
     */
    public static final String PENDING_CODE = "PENDING";

    static {
        if (!PENDING_CODE.equals(PENDING.name())) {
            throw new ExceptionInInitializerError("动态图状态常量必须等于枚举名");
        }
    }

    /**
     * 是否为这个状态。
     *
     * @param value 库存的状态名
     * @return 相同则为 true
     */
    public boolean matches(String value) {
        return name().equals(value);
    }
}
