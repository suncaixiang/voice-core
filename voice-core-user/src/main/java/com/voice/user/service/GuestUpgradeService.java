package com.voice.user.service;

import com.voice.user.model.command.GuestUpgradeCommand;

import java.util.function.BiConsumer;

/**
 * 保留原用户号和登录会话，将游客升级为待完善资料的正式账号。
 *
 * @author scx
 */
public interface GuestUpgradeService {
    /**
     * 账号锁内先同步退房，再完成正式注册。
     *
     * @param command 当前登录游客及其平台授权
     * @param leaveByLoginSession App 传入的退房操作，按用户号和登录编号清理，失败时抛出异常
     */
    void upgrade(GuestUpgradeCommand command, BiConsumer<String, String> leaveByLoginSession);
}
