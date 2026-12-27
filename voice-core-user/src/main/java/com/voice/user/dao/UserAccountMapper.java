package com.voice.user.dao;

import com.voice.user.model.LoginAccount;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.model.command.CompleteProfileCommand;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户账号。
 *
 * @author scx
 */
@Mapper
public interface UserAccountMapper extends BaseMapper<UserAccountDO> {
    /** 按用户号顺序锁定本批注销涉及的账号，与双人关系变更采用相同顺序。 */
    @Select("""
            <script>
            SELECT user_id, account_type, status FROM user_account WHERE user_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            ORDER BY user_id FOR UPDATE
            </script>
            """)
    List<UserAccountDO> lockCancellationAccounts(@Param("ids") List<String> ids);

    /**
     * 查询这台设备上仍可使用的游客。
     *
     * @param deviceId 设备号
     * @return 正常状态的游客，没有时为空
     */
    @Select("""
            SELECT * FROM user_account
            WHERE register_device_id = #{deviceId}
              AND account_type = 'GUEST'
              AND status = 'NORMAL'
            LIMIT 1
            """)
    UserAccountDO getActiveGuest(@Param("deviceId") String deviceId);

    /** 转正只更新正式注册信息，保留游客的用户号、个人资料、审核结果和登录时间。 */
    @Update("""
            UPDATE user_account
            SET account_type = 'REGULAR', status = 'INCOMPLETE', login_method = #{method},
                register_device_id = #{deviceId}, register_ip = #{ip}, registered_at = #{registeredAt}
            WHERE user_id = #{userId} AND account_type = 'GUEST' AND status = 'NORMAL'
            """)
    int upgradeGuest(@Param("userId") String userId, @Param("method") String method,
                     @Param("deviceId") String deviceId, @Param("ip") String ip,
                     @Param("registeredAt") LocalDateTime registeredAt);

    /**
     * 这台设备上占用注册名额的普通用户数量。游客、未完成资料和已注销不计入。
     *
     * @param deviceId 设备号
     * @return 数量
     */
    @Select("""
            SELECT COUNT(*) FROM user_account
            WHERE register_device_id = #{deviceId}
              AND account_type = 'REGULAR'
              AND status IN ('NORMAL', 'BANNED')
            """)
    int countDeviceQuota(@Param("deviceId") String deviceId);

    /**
     * 这个 IP 上占用注册名额的普通用户数量。
     *
     * @param ip 客户端 IP
     * @return 数量
     */
    @Select("""
            SELECT COUNT(*) FROM user_account
            WHERE register_ip = #{ip}
              AND account_type = 'REGULAR'
              AND status IN ('NORMAL', 'BANNED')
            """)
    int countIpQuota(@Param("ip") String ip);

    /**
     * 8 位用户号是否已被使用。
     *
     * @param userId 8 位用户号
     * @return 数量
     */
    @Select("SELECT COUNT(*) FROM user_account WHERE user_id = #{userId}")
    int countByUserId(@Param("userId") String userId);

    /**
     * 按 8 位用户号读取账号。
     *
     * @param userId 8 位用户号
     * @return 账号，没有时为空
     */
    @Select("""
            SELECT * FROM user_account
            WHERE user_id = #{userId}
            LIMIT 1
            """)
    UserAccountDO getByUserId(@Param("userId") String userId);

    /** 建房时先锁定同一个房主账号，再检查其建房资格，避免并发重复建房。 */
    @Select("SELECT user_id, account_type, status, country_code FROM user_account WHERE user_id=#{userId} FOR UPDATE")
    UserAccountDO lockRoomOwner(@Param("userId") String userId);

    /** 成员需要区分游客，注销账号由业务层保留名单位置、隐藏资料。 */
    @Select("""
            <script>
            SELECT user_id, nickname, avatar_key, status, account_type FROM user_account WHERE user_id IN
            <foreach collection="userIds" item="uid" open="(" separator="," close=")">#{uid}</foreach>
            </script>
            """)
    List<UserAccountDO> listMemberProfiles(@Param("userIds") List<String> userIds);

    /** 动态作者、评论及回复展示只取公开字段和可见性判定列。 */
    @Select("""
            <script>
            SELECT id, user_id, nickname, avatar_key, status, account_type FROM user_account WHERE user_id IN
            <foreach collection="userIds" item="uid" open="(" separator="," close=")">#{uid}</foreach>
            </script>
            """)
    List<UserAccountDO> listMomentProfiles(@Param("userIds") List<String> userIds);

    /** App 的身份和本人中心共用本次认证快照，避免查注册设备和时间字段。 */
    @Select("""
            SELECT id, user_id, account_type, status, login_method, nickname, introduction,
                   avatar_key, background_key, gender, birth_date, country_code
            FROM user_account WHERE user_id=#{userId}
            """)
    LoginAccount loginAccount(@Param("userId") String userId);

    /** 长连接握手只核对实时账号状态。 */
    @Select("SELECT status FROM user_account WHERE user_id=#{userId}")
    String loginStatus(@Param("userId") String userId);

    /** 按页批量查房间黑名单展示字段，注销账号不再展示资料。 */
    @Select("""
            <script>
            SELECT user_id, nickname, avatar_key FROM user_account
            WHERE status != 'CANCELLED' AND user_id IN
            <foreach collection="userIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<UserAccountDO> listRoomProfiles(@Param("userIds") List<String> userIds);

    /**
     * 按 8 位用户号批量读取。调用方保证列表非空。
     *
     * @param userIds 8 位用户号
     * @return 账号，没有的号不出现
     */
    @Select("""
            <script>
            SELECT * FROM user_account
            WHERE user_id IN
            <foreach collection="userIds" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<UserAccountDO> listByUserIds(@Param("userIds") List<String> userIds);

    /** 在线用户名单按非空用户号批量查公开资料，过滤封禁和注销账号。生日仅用于计算周岁。 */
    @Select("""
            <script>
            SELECT user_id, nickname, avatar_key, gender, birth_date, country_code, status, account_type
            FROM user_account
            WHERE user_id IN
            <foreach collection="userIds" item="id" open="(" separator="," close=")">#{id}</foreach>
              AND status IN ('NORMAL', 'INCOMPLETE')
            </script>
            """)
    List<UserAccountDO> listOnlineProfiles(@Param("userIds") List<String> userIds);

    /** 批量读取可展示的账号头像。只取公开键和选择默认图所需的性别。调用方保证列表非空。 */
    @Select("""
            <script>
            SELECT user_id, avatar_key, gender FROM user_account
            WHERE user_id IN
            <foreach collection="userIds" item="id" open="(" separator="," close=")">#{id}</foreach>
              AND status IN ('NORMAL', 'INCOMPLETE')
            </script>
            """)
    List<UserAccountDO> listPublicAvatars(@Param("userIds") List<String> userIds);

    /** 仅关联操作读取账号当前图片、国家、资格和注册维度，持锁至关联写入提交。 */
    @Select("""
            SELECT id, user_id, account_type, status, country_code, avatar_key, background_key,
                   register_device_id, register_ip
            FROM user_account WHERE user_id = #{userId} FOR UPDATE
            """)
    UserAccountDO lockProfile(@Param("userId") String userId);

    /** 独立编辑不读取整行快照。未传字段不在 SET 中，空简介明确写为 NULL。 */
    @Update("""
            <script>
            UPDATE user_account SET nickname=#{profile.nickname}, gender=#{profile.gender},
              birth_date=#{profile.birthDate}
              <if test="profile.introduction != null">, introduction=NULLIF(#{profile.introduction}, '')</if>
              <if test="profile.countryCode != null">, country_code=#{profile.countryCode}</if>
            WHERE user_id=#{userId} AND status IN ('INCOMPLETE','NORMAL')
            </script>
            """)
    int updateProfile(@Param("userId") String userId, @Param("profile") CompleteProfileCommand profile);

    /** 领取名额只允许从未完成状态迁移一次。 */
    @Update("""
            UPDATE user_account SET status='NORMAL', profile_completed_at=#{time}
            WHERE id=#{id} AND account_type='REGULAR' AND status='INCOMPLETE'
            """)
    int completeProfile(@Param("id") long id, @Param("time") LocalDateTime time);

    /** 只改注销字段，首次注销的时间不能被重试覆盖。 */
    @Update("UPDATE user_account SET status='CANCELLED', cancelled_at=#{time} WHERE user_id=#{userId} AND status!='CANCELLED'")
    int cancel(@Param("userId") String userId, @Param("time") LocalDateTime time);

    /** 登录补图不能绕过待审或拒绝时的空默认头像。只检查当前用户最近一次头像申请。 */
    @Update("""
            UPDATE user_account a SET avatar_key = #{objectKey}
            WHERE a.id = #{id} AND (a.avatar_key IS NULL OR a.avatar_key = '')
              AND COALESCE((SELECT c.status FROM media_change_request c
                            WHERE c.user_id = a.user_id AND c.scene = 'AVATAR'
                            ORDER BY c.id DESC LIMIT 1), '') NOT IN ('REVIEWING', 'REJECTED')
            """)
    int fillPlatformAvatar(@Param("id") long id, @Param("objectKey") String objectKey);

    /** 资料提交和图片审核共用账号锁，避免用登录时的旧快照覆盖刚生效的结论。 */
    @Select("SELECT id, user_id, gender, avatar_key, background_key FROM user_account WHERE user_id = #{userId} FOR UPDATE")
    UserAccountDO lockImages(@Param("userId") String userId);

    /**
     * 锁定账号，第三方身份变更、关系写入和统计校准共用账号行锁。涉及两个账号时按 8 位号升序加锁。
     */
    @Select("SELECT id, user_id, status, account_type FROM user_account WHERE user_id = #{userId} FOR UPDATE")
    UserAccountDO lockRelationAccount(@Param("userId") String userId);

    /**
     * 从账号表扫主键，统计行缺失的账号也会进入校准。
     */
    @Select("SELECT id FROM user_account WHERE id > #{afterId} ORDER BY id LIMIT #{limit}")
    List<Long> listIdsAfter(@Param("afterId") long afterId, @Param("limit") int limit);

    /**
     * 改已公开的头像。对象键为空时清掉。
     *
     * @param id        账号主键
     * @param objectKey 对象键，可空
     * @return 更新行数
     */
    @Update("UPDATE user_account SET avatar_key = #{objectKey} WHERE id = #{id}")
    int updateAvatarKey(@Param("id") long id, @Param("objectKey") String objectKey);

    /**
     * 改已公开的背景图。对象键为空时清掉。
     *
     * @param id        账号主键
     * @param objectKey 对象键，可空
     * @return 更新行数
     */
    @Update("UPDATE user_account SET background_key = #{objectKey} WHERE id = #{id}")
    int updateBackgroundKey(@Param("id") long id, @Param("objectKey") String objectKey);

    /**
     * 记下最近一次登录成功的时间。心跳不写。
     *
     * @param userId 8 位用户号
     * @param time   本次登录成功时间，GMT+3
     * @return 更新行数
     */
    @Update("UPDATE user_account SET last_login_at = #{time} WHERE user_id = #{userId} AND status != 'CANCELLED'")
    int updateLastLoginAt(@Param("userId") String userId, @Param("time") LocalDateTime time);

    /**
     * 记下从离线变为在线的时间。心跳不写。
     *
     * @param userId 8 位用户号
     * @param time   这次边沿时间，GMT+3
     * @return 更新行数
     */
    @Update("UPDATE user_account SET last_online_at = #{time} WHERE user_id = #{userId}")
    int updateLastOnlineAt(@Param("userId") String userId, @Param("time") LocalDateTime time);

    /** 单次超时扫描只更新该批明确离线的账号，避免逐行访问数据库。 */
    @Update("""
            <script>
            UPDATE user_account SET last_offline_at = #{time}
            WHERE user_id IN
            <foreach collection="ids" item="user" open="(" separator="," close=")">#{user}</foreach>
            AND (last_offline_at IS NULL OR last_offline_at &lt; #{time})
            AND (last_online_at IS NULL OR last_online_at &lt;= #{time})
            </script>
            """)
    int updateOfflineBatch(@Param("ids") List<String> ids, @Param("time") LocalDateTime time);

    /**
     * 记下全部连接失效的时间。心跳不写。
     *
     * @param userId 8 位用户号
     * @param time   这次边沿时间，GMT+3
     * @return 更新行数
     */
    @Update("UPDATE user_account SET last_offline_at = #{time} WHERE user_id = #{userId}")
    int updateLastOfflineAt(@Param("userId") String userId, @Param("time") LocalDateTime time);
}
