package com.voice.user.enums;

/**
 * 人工复审状态。通过显示原图，拒绝显示默认图，结论优先于机审。
 *
 * @author scx
 */
public enum HumanReviewStatus {
    /** 等待运营处理，期间机审结论可以生效。 */
    PENDING,
    /** 运营通过。 */
    PASS,
    /** 运营拒绝。 */
    REJECT;

    /**
     * Mapper 注解要用编译期常量，取值与 {@link #PENDING} 的名字相同。
     */
    public static final String PENDING_CODE = "PENDING";

    static {
        if (!PENDING.name().equals(PENDING_CODE)) {
            throw new ExceptionInInitializerError("人工复审状态常量必须等于枚举名");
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
