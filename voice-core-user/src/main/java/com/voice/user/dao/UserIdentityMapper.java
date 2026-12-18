package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.dataobject.UserIdentityDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 第三方登录绑定。
 *
 * @author scx
 */
@Mapper
public interface UserIdentityMapper extends BaseMapper<UserIdentityDO> {
    /**
     * 按登录平台和平台用户号查询绑定。
     *
     * @param provider 登录方式
     * @param subject 平台侧用户号
     * @return 绑定记录，没有时为空
     */
    @Select("""
            SELECT * FROM user_identity
            WHERE provider = #{provider}
              AND provider_subject = #{subject}
            LIMIT 1
            """)
    UserIdentityDO getByProvider(@Param("provider") String provider, @Param("subject") String subject);

    /**
     * 写入这次登录拿到的平台邮箱。没有邮箱时不要调用。
     *
     * @param id    绑定主键
     * @param email 平台邮箱
     * @return 更新行数
     */
    @Update("UPDATE user_identity SET email = #{email} WHERE id = #{id}")
    int updateEmail(@Param("id") long id, @Param("email") String email);
}
