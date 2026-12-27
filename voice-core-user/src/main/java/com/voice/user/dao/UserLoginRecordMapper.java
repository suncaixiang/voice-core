package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.dataobject.UserLoginRecordDO;
import com.voice.user.dto.ClientStamp;
import com.voice.user.enums.LoginMethod;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 追加正式账号的三方授权记录，供登录页按设备号查询。
 *
 * @author scx
 */
@Mapper
public interface UserLoginRecordMapper extends BaseMapper<UserLoginRecordDO> {
    /** 表内仅有三方登录和转正记录，按设备索引命中一条即可。 */
    @Select("SELECT EXISTS (SELECT 1 FROM user_login_record WHERE device_id = #{deviceId})")
    boolean hasThirdPartyLogin(@Param("deviceId") String deviceId);

    /** 用户号和授权方式来自本次验证，客户端信息取自请求头。 */
    @Insert("""
            INSERT INTO user_login_record
                (user_id, device_id, login_method, platform, app_version, device_model, os_version, client_language, login_ip)
            VALUES
                (#{userId}, #{client.deviceId}, #{method}, #{client.platform}, #{client.appVersion},
                 #{client.deviceModel}, #{client.osVersion}, #{client.language}, #{ip})
            """)
    void recordLogin(@Param("userId") String userId, @Param("method") LoginMethod method,
                     @Param("client") ClientStamp client, @Param("ip") String ip);
}
