package com.voice.user.enums;

/**
 * 机器初审状态。人工待审时，明确的机审结论立即生效。
 *
 * @author scx
 */
public enum MachineReviewStatus {
    /** 还没调用内容安全。 */
    PENDING,
    /** 内容安全判定可以公开。 */
    PASS,
    /** 内容安全判定不能公开。 */
    REJECT,
    /** 未配置、无权限、超时或审核服务异常。 */
    UNAVAILABLE;

    /**
     * Mapper 注解要用编译期常量，取值与 {@link #PASS} 的名字相同。
     */
    public static final String PASS_CODE = "PASS";
    /**
     * Mapper 注解要用编译期常量，取值与 {@link #PENDING} 的名字相同。
     */
    public static final String PENDING_CODE = "PENDING";
    /**
     * Mapper 注解要用编译期常量，取值与 {@link #UNAVAILABLE} 的名字相同。
     */
    public static final String UNAVAILABLE_CODE = "UNAVAILABLE";

    static {
        if (!PASS.name().equals(PASS_CODE)
                || !PENDING.name().equals(PENDING_CODE)
                || !UNAVAILABLE.name().equals(UNAVAILABLE_CODE)) {
            throw new ExceptionInInitializerError("机器初审状态常量必须等于枚举名");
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
