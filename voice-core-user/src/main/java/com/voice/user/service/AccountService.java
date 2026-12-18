package com.voice.user.service;

import com.voice.user.bo.ProfileResultBO;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserIdentityDO;
import com.voice.user.model.command.CompleteProfileCommand;
import com.voice.user.model.command.RegularAccountCommand;

/**
 * 账号的创建、升级、完善资料和注销。
 *
 * @author scx
 */
public interface AccountService {
    /**
     * 按内部主键查询账号。
     *
     * @param id 数据库自增主键
     * @return 账号，不存在时为空
     */
    UserAccountDO get(long id);

    /**
     * 按 8 位用户号查询账号。
     *
     * @param userId 对外的 8 位用户号
     * @return 账号，没有时为空
     */
    UserAccountDO getByUserId(String userId);

    /**
     * 登录签发新会话成功后写最近登录时间。刷新和心跳不写。
     *
     * @param userId 8 位用户号
     */
    void markLastLoginAt(String userId);

    /**
     * 查询这台设备上仍可使用的游客。已注销或已升级的账号不算。
     *
     * @param deviceId 设备号
     * @return 正常状态的游客，没有时为空
     */
    UserAccountDO getActiveGuest(String deviceId);

    /**
     * 按登录平台和平台用户号查询绑定。
     *
     * @param provider 登录方式
     * @param subject 平台侧用户号
     * @return 绑定记录，没有时为空
     */
    UserIdentityDO getIdentity(String provider, String subject);

    /**
     * 这次登录拿到平台邮箱时写入绑定。空邮箱不覆盖已有值。
     *
     * @param identityId 绑定主键
     * @param email      平台邮箱
     */
    void rememberProviderEmail(long identityId, String email);

    /**
     * 创建游客。同一设备已有正常游客时直接返回原账号，不重新分配 8 位用户 ID。
     *
     * @param deviceId 设备号
     * @param ip 客户端 IP
     * @return 游客账号
     */
    UserAccountDO saveGuest(String deviceId, String ip);

    /**
     * 用第三方身份新建普通用户。创建时类型就是普通用户，资料未完成，并计入设备、IP 名额。
     *
     * @param command 登录方式、平台用户号、昵称、设备号和 IP
     * @return 新建的普通用户
     */
    UserAccountDO saveRegular(RegularAccountCommand command);

    /**
     * 账号还没有已公开头像时，写入三方登录转存的对象键。已有头像不覆盖。
     *
     * @param account 当前账号
     * @param objectKey 已公开的头像对象键
     */
    void publishAvatar(UserAccountDO account, String objectKey);

    /**
     * 保存完善资料。未满 18 岁保持资料未完成，不占名额。名额已满时资料仍然保存，由接口再返回错误。
     *
     * @param account 当前普通用户
     * @param command 要写入的资料
     * @return 保存后的账号和结果
     */
    ProfileResultBO complete(UserAccountDO account, CompleteProfileCommand command);

    /**
     * 更新资料。任何账号都可以调用。校验和完善资料相同，不修改账号状态。
     *
     * @param account 当前账号
     * @param command 要写入的资料
     * @return 保存后的账号
     */
    UserAccountDO updateProfile(UserAccountDO account, CompleteProfileCommand command);

    /**
     * 用户注销。状态改为已注销，并删除第三方绑定，同一平台号可以再注册。8 位用户 ID 不回收。
     *
     * @param account 当前账号
     */
    void cancel(UserAccountDO account);

    /**
     * 删除一条已经失效的绑定，避免挡住同一平台号重新注册。
     *
     * @param identityId 绑定主键
     */
    void removeIdentity(long identityId);
}
