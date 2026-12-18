package com.voice.user.enums;

/**
 * 动态帖级状态。
 *
 * @author scx
 */
public enum MomentStatus {
    /** 还有图未出最终结论。只对本人可见。 */
    PENDING,
    /** 正文非空或有图片通过，且审核结束。个人主页和广场可见。 */
    COMPLETED,
    /** 纯图片动态全部被拒绝。 */
    FAILED,
    /** 作者或运营软删。App 不再返回。 */
    DELETED;

    /**
     * Mapper 注解要用编译期常量，取值与 {@link #PENDING} 的名字相同。
     */
    public static final String PENDING_CODE = "PENDING";
    /**
     * Mapper 注解要用编译期常量，取值与 {@link #COMPLETED} 的名字相同。
     */
    public static final String COMPLETED_CODE = "COMPLETED";
    /**
     * Mapper 注解要用编译期常量，取值与 {@link #DELETED} 的名字相同。
     */
    public static final String DELETED_CODE = "DELETED";

    static {
        if (!PENDING_CODE.equals(PENDING.name())
                || !COMPLETED_CODE.equals(COMPLETED.name())
                || !DELETED_CODE.equals(DELETED.name())) {
            throw new ExceptionInInitializerError("动态状态常量必须等于枚举名");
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
