package com.voice.config.dao;

import com.voice.config.dataobject.UserSettingDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 用户设置。表在用户库 user_setting，只有 id 为 1 的一行。
 *
 * @author scx
 */
@Mapper
public interface UserSettingMapper {
    /** 普通读取与写入前的锁定读取共用完整字段。 */
    String DETAIL = """
            SELECT id, device_register_limit, ip_register_limit,
                   default_background_key, default_moment_key,
                   default_avatar_male_key, default_avatar_female_key, default_avatar_undisclosed_key,
                   following_limit, friend_limit,
                   created, modified
            FROM user_setting
            WHERE id = 1
            """;

    /**
     * 读取唯一的一行设置。
     *
     * @return 用户设置，没有这一行时为空
     */
    @Select(DETAIL)
    UserSettingDO getSingleton();

    /** 按配置主键取得最新值，锁保持到修改与审计快照生成结束。 */
    @Select(DETAIL + " FOR UPDATE")
    UserSettingDO lockSingleton();

    /**
     * 修改注册上限、关注上限、好友上限和默认图。
     *
     * @param row 主键、四项上限和默认图对象键
     * @return 更新行数
     */
    @Update("""
            UPDATE user_setting
            SET device_register_limit = #{deviceRegisterLimit},
                ip_register_limit = #{ipRegisterLimit},
                default_background_key = #{defaultBackgroundKey},
                default_moment_key = #{defaultMomentKey},
                default_avatar_male_key = #{defaultAvatarMaleKey},
                default_avatar_female_key = #{defaultAvatarFemaleKey},
                default_avatar_undisclosed_key = #{defaultAvatarUndisclosedKey},
                following_limit = #{followingLimit},
                friend_limit = #{friendLimit}
            WHERE id = #{id}
            """)
    int update(UserSettingDO row);
}
