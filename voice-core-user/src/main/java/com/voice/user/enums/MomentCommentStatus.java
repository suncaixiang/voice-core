package com.voice.user.enums;

/**
 * 动态评论状态。
 *
 * @author scx
 */
public enum MomentCommentStatus {
    /** 正常，App 评论列表返回。 */
    NORMAL,
    /** 软删。App 不返回，运营列表可查。 */
    DELETED;

    /**
     * Mapper 注解要用编译期常量，取值与 {@link #NORMAL} 的名字相同。
     */
    public static final String NORMAL_CODE = "NORMAL";
    /**
     * Mapper 注解要用编译期常量，取值与 {@link #DELETED} 的名字相同。
     */
    public static final String DELETED_CODE = "DELETED";

    static {
        if (!NORMAL_CODE.equals(NORMAL.name()) || !DELETED_CODE.equals(DELETED.name())) {
            throw new ExceptionInInitializerError("评论状态常量必须等于枚举名");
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
