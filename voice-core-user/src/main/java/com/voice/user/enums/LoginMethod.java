package com.voice.user.enums;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;

import java.util.List;

/**
 * 登录方式。只有 Facebook、Google、Apple 和游客。
 *
 * @author scx
 */
public enum LoginMethod {
    /** Facebook 登录。 */
    FACEBOOK,
    /** Google 登录。 */
    GOOGLE,
    /** Apple 登录。 */
    APPLE,
    /** 游客登录。不使用平台身份令牌。 */
    GUEST;

    /** 账号设置页按固定顺序展示三个可绑定的平台，游客不属于第三方身份。 */
    public static final List<LoginMethod> PROVIDERS = List.of(GOOGLE, FACEBOOK, APPLE);

    /** 统一登录和身份管理入口的编码转换，不把缺失的平台默认成游客。 */
    public static LoginMethod parse(String value) {
        if (value != null) {
            for (var method : values()) {
                if (method.name().equalsIgnoreCase(value.strip())) {
                    return method;
                }
            }
        }
        throw new BizException(ErrorCode.BAD_REQUEST, "登录方式不正确");
    }

    /** 仅平台身份可绑定或解绑。 */
    public void requireProvider() {
        if (!PROVIDERS.contains(this)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不支持的第三方平台");
        }
    }
}
