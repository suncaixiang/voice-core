package com.voice.config.service;

/**
 * 8 位用户号是否还能配到个人主页。已注销或不存在时不能保存，封禁仍可以。
 * 实现在用户模块，配置模块不直接查账号表。
 *
 * @author scx
 */
@FunctionalInterface
public interface UsableUserIds {
    /**
     * 这个用户号仍可配置。
     *
     * @param userId 8 位用户号
     * @return 存在且未注销时为 true
     */
    boolean usable(String userId);
}
