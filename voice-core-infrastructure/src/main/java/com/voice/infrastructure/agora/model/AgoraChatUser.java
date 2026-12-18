package com.voice.infrastructure.agora.model;

/**
 * 声网 Chat 用户。uuid 来自 REST 注册或查询。
 *
 * @author scx
 */
public record AgoraChatUser(
        /** 声网 username。 */
        String username,
        /** 声网内部 uuid。没有时为空。 */
        String uuid,
        /** 是否仍可登录。 */
        boolean activated
) {
}
