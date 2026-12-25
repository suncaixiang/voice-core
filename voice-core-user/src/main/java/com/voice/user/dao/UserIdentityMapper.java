package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.dataobject.UserIdentityDO;
import com.voice.user.enums.LoginMethod;
import com.voice.user.model.LoginIdentity;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 第三方登录绑定。
 *
 * @author scx
 */
@Mapper
public interface UserIdentityMapper extends BaseMapper<UserIdentityDO> {
    /** 只读平台列，账号设置页无需加载平台用户号和邮箱。 */
    @Select("SELECT provider FROM user_identity WHERE user_id = #{userId}")
    List<LoginMethod> listProviders(@Param("userId") String userId);

    /** 先锁本人账号，再读取最新绑定，避免并发解绑后漏掉最后一个平台。 */
    @Select("SELECT provider FROM user_identity WHERE user_id = #{userId} FOR UPDATE")
    List<LoginMethod> lockProviders(@Param("userId") String userId);

    /** 解绑只释放当前账号的指定平台。 */
    @Delete("DELETE FROM user_identity WHERE user_id = #{userId} AND provider = #{provider}")
    int deleteProvider(@Param("userId") String userId, @Param("provider") String provider);

    /** 注销释放平台号，仅删除当前用户自己的绑定。 */
    @Delete("DELETE FROM user_identity WHERE user_id = #{userId}")
    void deleteByUserId(@Param("userId") String userId);

    /**
     * 按登录平台和平台用户号查询绑定。
     *
     * @param provider 登录方式
     * @param subject 平台侧用户号
     * @return 绑定记录，没有时为空
     */
    @Select("""
            SELECT id, user_id FROM user_identity
            WHERE provider = #{provider}
              AND provider_subject = #{subject}
            LIMIT 1
            """)
    LoginIdentity getByProvider(@Param("provider") String provider, @Param("subject") String subject);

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
