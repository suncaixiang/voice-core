package com.voice.user.enums;

/**
 * 删评时的操作角色。本人、楼主都是用户账号，运营是后台账号。
 *
 * @author scx
 */
public enum MomentCommentDeleteRole {
    /** 评论本人。 */
    SELF,
    /** 该动态作者。 */
    MOMENT_OWNER,
    /** 运营后台。 */
    ADMIN;

    /**
     * 是否为这个角色。
     *
     * @param value 库存的角色名
     * @return 相同则为 true
     */
    public boolean matches(String value) {
        return name().equals(value);
    }
}
