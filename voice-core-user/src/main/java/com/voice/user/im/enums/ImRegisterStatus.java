package com.voice.user.im.enums;

/**
 * 本地 IM 账号相对声网的注册进度。
 *
 * @author scx
 */
public enum ImRegisterStatus {
    /** 已写入本地，还没在声网注册成功。 */
    PENDING,
    /** 声网已有该用户，本地记下了 uuid。 */
    REGISTERED,
    /** 最近一次注册失败，定时任务会再试。 */
    FAILED,
    /** 游客不注册声网 IM，补偿任务已终止。 */
    SKIPPED_GUEST,
    /** 业务账号已注销，只允许重试删除远端账号。 */
    DELETE_PENDING;

    /**
     * 是否已经和这个名字对上。
     */
    public boolean matches(String value) {
        return name().equals(value);
    }
}
