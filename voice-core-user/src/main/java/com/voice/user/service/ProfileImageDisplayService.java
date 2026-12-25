package com.voice.user.service;

import com.voice.user.model.ProfileImagePair;
import java.util.List;
import java.util.Map;

/**
 * 个人图片展示。本人请求可读取最新提交，公开查询只使用账号公开键。
 *
 * @author scx
 */
public interface ProfileImageDisplayService {
    /** 查看资料。查看人来自登录会话，匿名时为空。 */
    ProfileImagePair profile(String viewer, String userId, String gender, String avatar, String background);

    /** 批量读取本页头像，只有当前查看人的头像允许使用待审图。 */
    Map<String, String> avatars(String viewer, List<String> userIds);
}
