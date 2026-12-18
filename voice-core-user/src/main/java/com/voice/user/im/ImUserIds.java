package com.voice.user.im;

/**
 * 8 位用户号转成稳定的声网 username。
 *
 * @author scx
 */
public final class ImUserIds {
    private ImUserIds() {
    }

    /**
     * 8 位用户号转成声网 username。
     *
     * @param userId 8 位用户号
     * @return 例如 u59765974
     */
    public static String of(String userId) {
        return "u" + userId;
    }
}
