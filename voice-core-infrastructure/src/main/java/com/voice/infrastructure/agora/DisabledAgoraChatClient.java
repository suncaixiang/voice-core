package com.voice.infrastructure.agora;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.infrastructure.agora.model.AgoraChatUser;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * 未配齐时的 Chat 客户端。调用会明确失败，不会假装成功。
 *
 * @author scx
 */
final class DisabledAgoraChatClient implements AgoraChatClient {
    @Override
    public boolean ready() {
        return false;
    }

    @Override
    public String appId() {
        return "";
    }

    @Override
    public String userToken(String username, Duration ttl) {
        throw unavailable();
    }

    @Override
    public AgoraChatUser register(String username) {
        throw unavailable();
    }

    @Override
    public AgoraChatUser get(String username) {
        throw unavailable();
    }

    @Override
    public void block(String owner, String peer) {
        throw unavailable();
    }

    @Override
    public void unblock(String owner, String peer) {
        throw unavailable();
    }

    @Override
    public void deactivate(String username) {
        throw unavailable();
    }

    @Override
    public void activate(String username) {
        throw unavailable();
    }

    @Override
    public void disconnect(String username) {
        throw unavailable();
    }

    @Override
    public void delete(String username) {
        throw unavailable();
    }

    @Override
    public void sendCustom(String from, List<String> to, String event, Map<String, String> extra) {
        throw unavailable();
    }

    private static BizException unavailable() {
        return new BizException(ErrorCode.IM_UNAVAILABLE);
    }
}
