package com.voice.user.dto;

import com.voice.common.text.Texts;

/**
 * 平台校验后的身份。邮箱只入库，不回给客户端。
 *
 * @author scx
 */
public record PlatformIdentityDTO(
        /** 平台侧用户号。 */
        String subject,
        /** 平台昵称。没有时为空。 */
        String nickname,
        /** 平台头像地址。没有时为空。 */
        String avatarUrl,
        /** 平台邮箱。没有授权或令牌里没有时为空。 */
        String email
) {
    /**
     * 邮箱去掉首尾空白。空串当成没有。
     */
    public PlatformIdentityDTO {
        // 空串和没授权一样，不把空白邮箱入库。
        email = Texts.blankToNull(email);
    }
}
