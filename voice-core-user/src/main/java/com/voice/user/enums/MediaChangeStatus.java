package com.voice.user.enums;

/**
 * App 用户换图申请的状态。
 *
 * @author scx
 */
public enum MediaChangeStatus {
    /** 人工待审。机审通过时已可展示原图。 */
    REVIEWING,
    /** 审核通过，新图已经公开。 */
    PASSED,
    /** 人工拒绝，使用默认图。 */
    REJECTED,
    /** 用户改用了另一张图，或清掉了这张图。 */
    CANCELLED;

    /**
     * Mapper 注解要用编译期常量，取值与 {@link #REVIEWING} 的名字相同。
     */
    public static final String REVIEWING_CODE = "REVIEWING";

    static {
        if (!REVIEWING.name().equals(REVIEWING_CODE)) {
            throw new ExceptionInInitializerError("换图状态常量必须等于枚举名");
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
