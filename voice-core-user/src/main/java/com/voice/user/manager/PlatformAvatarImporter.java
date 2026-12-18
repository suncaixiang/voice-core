package com.voice.user.manager;

import com.voice.infrastructure.web.PublicHttps;
import com.voice.user.service.MediaResourceService;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 把登录拿到的三方头像下载下来，存成自己的对象键。失败不影响登录。
 *
 * @author scx
 */
@Component
public class PlatformAvatarImporter {
    private static final Logger log = LoggerFactory.getLogger(PlatformAvatarImporter.class);
    private static final int URL_LIMIT = 2048;
    private static final int MAX_BYTES = 5 * 1024 * 1024;
    /** 与 App 和后台复用资源写入，只对注册时的初始头像直接放行。 */
    @Resource
    private MediaResourceService resources;

    /**
     * 下载并写入头像目录。地址无效、下载失败或图片不合格时返回空。
     *
     * @param avatarUrl 平台头像地址，必须是 https
     * @return 对象键，没保存时为空
     */
    public String store(String avatarUrl) {
        if (avatarUrl == null || avatarUrl.isBlank()) {
            return null;
        }
        try {
            byte[] body = PublicHttps.read(avatarUrl.strip(), URL_LIMIT, MAX_BYTES);
            return resources.importPlatformAvatar(body);
        } catch (Exception ex) {
            log.warn("三方头像未保存");
            return null;
        }
    }
}
