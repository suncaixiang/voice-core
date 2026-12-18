package com.voice.user.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.config.dataobject.UserSettingDO;
import com.voice.config.service.UserSettingService;
import com.voice.user.bo.ProfileResultBO;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserIdentityDO;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dao.UserIdentityMapper;
import com.voice.user.dao.UserStatisticsMapper;
import com.voice.user.model.command.CompleteProfileCommand;
import com.voice.user.model.command.RegularAccountCommand;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import com.voice.user.enums.Gender;
import com.voice.user.enums.LoginMethod;
import com.voice.user.enums.ProfileOutcome;
import com.voice.infrastructure.media.ImageScene;
import com.voice.user.util.ProfileImages;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.service.MediaChangeService;
import com.voice.user.service.MediaResourceService;
import com.voice.user.service.MediaReviewService;
import com.voice.user.service.AccountService;
import com.voice.user.im.service.ImAccountService;
import com.voice.config.service.CountryService;
import com.voice.config.service.SensitiveWordService;
import com.voice.user.util.Ages;
import com.voice.user.util.Introductions;
import com.voice.user.util.GuestNames;
import com.voice.user.util.Nicknames;
import com.voice.user.util.OrdinaryUserIds;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 账号的创建、升级、完善资料和注销。
 *
 * @author scx
 */
@Service
public class AccountServiceImpl implements AccountService {
    private static final int ID_ATTEMPTS = 20;
    @Resource
    private UserAccountMapper accounts;
    @Resource
    private UserIdentityMapper identities;
    /** 第三方绑定和平台邮箱。 */
    @Resource
    private AccountIdentitySupport identityBindings;
    /** 注册时插入关注统计 0 行。 */
    @Resource
    private UserStatisticsMapper statistics;
    @Resource
    private SensitiveWordService sensitiveWords;
    /** 设备和 IP 的注册上限。 */
    @Resource
    private UserSettingService userSettings;
    /** 启用国家。资料里的二位代码必须在这份配置里。 */
    @Resource
    private CountryService countryCatalog;
    @Resource
    private MediaResourceService mediaResources;
    @Resource
    private MediaChangeService mediaChanges;
    @Resource
    private MediaReviewService mediaReviews;
    /** 新建账号时写入 IM PENDING。REST 等事务提交后再调。 */
    @Resource
    private ImAccountService imAccounts;

    /**
     * 按内部主键查询账号。
     *
     * @param id 数据库自增主键
     * @return 账号，不存在时为空
     */
    @Override
    public UserAccountDO get(long id) {
        return accounts.selectById(id);
    }

    /**
     * 按 8 位用户号查询账号。
     *
     * @param userId 对外的 8 位用户号
     * @return 账号，没有时为空
     */
    @Override
    public UserAccountDO getByUserId(String userId) {
        // 空号不查库，避免把空白当成一个用户号去匹配。
        if (userId == null || userId.isBlank()) {
            return null;
        }
        return accounts.getByUserId(userId.strip());
    }

    /**
     * 登录签发新会话成功后写最近登录时间。刷新和心跳不写。
     *
     * @param userId 8 位用户号
     */
    @Override
    public void markLastLoginAt(String userId) {
        accounts.updateLastLoginAt(userId, AppClock.now());
    }

    /**
     * 查询这台设备上仍可使用的游客。已注销或已升级的账号不算。
     *
     * @param deviceId 设备号
     * @return 正常状态的游客，没有时为空
     */
    @Override
    public UserAccountDO getActiveGuest(String deviceId) {
        return accounts.getActiveGuest(deviceId);
    }

    /**
     * 按登录平台和平台用户号查询绑定。
     *
     * @param provider 登录方式
     * @param subject 平台侧用户号
     * @return 绑定记录，没有时为空
     */
    @Override
    public UserIdentityDO getIdentity(String provider, String subject) {
        return identities.getByProvider(provider, subject);
    }

    /**
     * 令牌里这次有邮箱才写。Apple 后续登录常常不再带邮箱，已有值要留着。
     */
    @Override
    public void rememberProviderEmail(long identityId, String email) {
        identityBindings.rememberEmail(identityId, email);
    }

    /**
     * 创建游客。同一设备已有正常游客时直接返回原账号，不重新分配 8 位用户 ID。
     *
     * @param deviceId 设备号
     * @param ip 客户端 IP
     * @return 游客账号
     */
    @Override
    @Transactional
    public UserAccountDO saveGuest(String deviceId, String ip) {
        // 重复游客登录复用原账号。并发创建由登录侧的设备锁挡住。
        UserAccountDO existing = accounts.getActiveGuest(deviceId);
        if (existing != null) {
            return existing;
        }
        UserAccountDO account = base(deviceId, ip);
        account.setAccountType(AccountType.GUEST.name());
        account.setStatus(AccountStatus.NORMAL.name());
        account.setLoginMethod(LoginMethod.GUEST.name());
        // 游客昵称是 Guest 加 4 或 5 个英文字母，不进资料页，也不占注册名额。
        account.setNickname(GuestNames.next());
        accounts.insert(account);
        // 关注统计从 0 开始。没有这一行时关注会再插入。
        statistics.insertIgnore(account.getUserId(), AppClock.now());
        imAccounts.enqueue(account.getUserId());
        return account;
    }

    /**
     * 用第三方身份新建普通用户。创建时类型就是普通用户，资料未完成，并计入设备、IP 名额。
     *
     * @param command 登录方式、平台用户号、昵称、设备号和 IP
     * @return 新建的普通用户
     */
    @Override
    @Transactional
    public UserAccountDO saveRegular(RegularAccountCommand command) {
        // 正式注册先占名额。游客、资料未完成、已注销都不计入。
        assertQuota(command.getDeviceId(), command.getIp());
        UserAccountDO account = base(command.getDeviceId(), command.getIp());
        account.setAccountType(AccountType.REGULAR.name());
        account.setStatus(AccountStatus.INCOMPLETE.name());
        account.setLoginMethod(command.getProvider());
        // 先按平台原文判断长度，通过后再替换屏蔽词。
        account.setNickname(maskNickname(Nicknames.optional(command.getNickname())));
        // 三方头像已经转成对象键。没有时留空，等用户以后自己提交。
        if (command.getAvatarKey() != null && !command.getAvatarKey().isBlank()) {
            account.setAvatarKey(command.getAvatarKey().strip());
        }
        // 国家等用户自己保存。登录只按 IP 返回预填，不写进账号。
        accounts.insert(account);
        // 关注统计从 0 开始。没有这一行时关注会再插入。
        statistics.insertIgnore(account.getUserId(), AppClock.now());
        identityBindings.bind(account.getUserId(), command.getProvider(), command.getSubject(), command.getEmail());
        imAccounts.enqueue(account.getUserId());
        return account;
    }

    /**
     * 只在已公开头像为空时写入。用户后来提交的头像不会被三方头像盖掉。
     */
    @Override
    public void publishAvatar(UserAccountDO account, String objectKey) {
        // 没有账号或没有可写的对象键时，不拿三方头像覆盖。
        if (account == null || account.getId() == null || objectKey == null || objectKey.isBlank()) {
            return;
        }
        // 用户已经有公开头像时，后来的三方头像不能盖掉。
        if (account.getAvatarKey() != null && !account.getAvatarKey().isBlank()) {
            return;
        }
        String key = objectKey.strip();
        // 没有配置默认头像时，审核中的空值或人工拒绝留下的空值也不能被登录补图覆盖。
        int updated = accounts.fillPlatformAvatar(account.getId(), key);
        // 条件更新没抢到说明并发已经写上了头像，内存对象保持原样。
        if (updated > 0) {
            account.setAvatarKey(key);
        }
    }

    /**
     * 保存完善资料。未满 18 岁保持资料未完成，不占名额。名额已满时资料仍然保存，由接口再返回错误。
     *
     * @param account 当前普通用户
     * @param command 要写入的资料
     * @return 保存后的账号和结果
     */
    @Override
    @Transactional
    public ProfileResultBO complete(UserAccountDO account, CompleteProfileCommand command) {
        if (!AccountType.REGULAR.matches(account.getAccountType()) || !AccountStatus.INCOMPLETE.matches(account.getStatus())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "当前账号不能完善资料");
        }
        fillProfile(account, command);
        LocalDate today = AppClock.today();
        // 年龄按 UTC+3 的日期计算。未满 18 岁不改成注销，绑定保留，用户可以改生日再提交。
        if (!Ages.adult(account.getBirthDate(), today)) {
            persist(account);
            return new ProfileResultBO(account, ProfileOutcome.UNDERAGE);
        }
        // 资料完成、状态变为正常时才重新核对名额。未完成和游客不占名额。
        UserSettingDO setting = userSettings.cached();
        if (accounts.countDeviceQuota(account.getRegisterDeviceId()) >= setting.getDeviceRegisterLimit()) {
            persist(account);
            return new ProfileResultBO(account, ProfileOutcome.DEVICE_LIMIT);
        }
        if (accounts.countIpQuota(account.getRegisterIp()) >= setting.getIpRegisterLimit()) {
            persist(account);
            return new ProfileResultBO(account, ProfileOutcome.IP_LIMIT);
        }
        account.setStatus(AccountStatus.NORMAL.name());
        account.setProfileCompletedAt(AppClock.now());
        persist(account);
        return new ProfileResultBO(account, ProfileOutcome.DONE);
    }

    /**
     * 更新资料。任何账号都可以调用。字段校验和完善资料相同，不改账号状态，也不重新占名额。
     */
    @Override
    @Transactional
    public UserAccountDO updateProfile(UserAccountDO account, CompleteProfileCommand command) {
        fillProfile(account, command);
        // 未满 18 岁整笔不保存，状态保持不变。
        if (!Ages.adult(account.getBirthDate(), AppClock.today())) {
            throw new BizException(ErrorCode.UNDERAGE);
        }
        persist(account);
        return account;
    }

    /**
     * 完善资料和更新资料共用的字段校验。先按原文判断长度，再替换屏蔽词。
     */
    private void fillProfile(UserAccountDO account, CompleteProfileCommand command) {
        account.setNickname(maskNickname(Nicknames.require(command.nickname())));
        account.setIntroduction(introduction(account.getIntroduction(), command.introduction()));
        // 首次完善资料也要按本次提交的性别选取默认头像。
        account.setGender(gender(command.gender()));
        applyImages(account, command);
        account.setBirthDate(command.birthDate());
        account.setCountryCode(country(command.countryCode(), account.getCountryCode()));
    }

    /**
     * 用户注销。状态改为已注销，并删除第三方绑定，同一平台号可以再注册。8 位用户 ID 不回收。
     *
     * @param account 当前账号
     */
    @Override
    @Transactional
    public void cancel(UserAccountDO account) {
        if (AccountStatus.CANCELLED.matches(account.getStatus())) {
            return;
        }
        account.setStatus(AccountStatus.CANCELLED.name());
        account.setCancelledAt(AppClock.now());
        persist(account);
        // 删掉绑定后，同一个平台用户号可以注册一个新账号。
        identities.delete(Wrappers.<UserIdentityDO>lambdaQuery().eq(UserIdentityDO::getUserId, account.getUserId()));
    }

    /**
     * 删除一条已经失效的绑定，避免挡住同一平台号重新注册。
     *
     * @param identityId 绑定主键
     */
    @Override
    public void removeIdentity(long identityId) {
        identities.deleteById(identityId);
    }

    /**
     * 正式注册前核对设备和 IP 名额。设备先查，IP 后查。只统计普通用户里的正常和封禁账号。
     */
    private void assertQuota(String deviceId, String ip) {
        UserSettingDO setting = userSettings.cached();
        // 设备先查。同一设备已经占满时不再看 IP，错误码才能对上设备限制。
        if (accounts.countDeviceQuota(deviceId) >= setting.getDeviceRegisterLimit()) {
            throw new BizException(ErrorCode.DEVICE_LIMIT);
        }
        // 设备还有名额时再卡 IP，两边都满时优先告诉用户是设备限制。
        if (accounts.countIpQuota(ip) >= setting.getIpRegisterLimit()) {
            throw new BizException(ErrorCode.IP_LIMIT);
        }
    }

    /**
     * 填 8 位用户 ID、注册设备和注册 IP。内部主键由数据库自增，账号类型由调用方再写。
     */
    private UserAccountDO base(String deviceId, String ip) {
        UserAccountDO account = new UserAccountDO();
        account.setUserId(allocateUserId());
        account.setRegisterDeviceId(deviceId);
        account.setRegisterIp(ip);
        account.setRegisteredAt(AppClock.now());
        return account;
    }

    /**
     * 分配普通 8 位用户 ID。跳过保留号段、保留前缀和靓号形态。用尽重试次数就让客户端稍后再试。
     */
    private String allocateUserId() {
        for (int i = 0; i < ID_ATTEMPTS; i++) {
            String userId = OrdinaryUserIds.random();
            // 随机号可能撞上靓号或已经分配的号，两种都不能用。
            if (OrdinaryUserIds.ordinary(userId) && accounts.countByUserId(userId) == 0) {
                return userId;
            }
        }
        throw new BizException(ErrorCode.BUSY);
    }

    /**
     * 昵称长度已经按原文判断。这里只替换完整的屏蔽词。
     */
    private String maskNickname(String nickname) {
        // 可选昵称没通过长度时是空，这里不再替换，避免把 null 送进屏蔽词。
        if (nickname == null) {
            return null;
        }
        return sensitiveWords.mask(nickname);
    }

    /**
     * 简介可选。不传则保留，传空串则清掉。先按原文限制长度，再替换屏蔽词。
     */
    private String introduction(String current, String requested) {
        // 不传简介表示这次不改，保留库里的原文。
        if (requested == null) {
            return current;
        }
        String introduction = Introductions.limit(requested);
        // 传了空串是清掉。空白不能再去做屏蔽词替换。
        if (introduction == null) {
            return null;
        }
        return sensitiveWords.mask(introduction);
    }

    /**
     * 本人和其他用户共用公开键。换图、清图与审核写回按同一账号串行执行。
     */
    private void applyImages(UserAccountDO account, CompleteProfileCommand command) {
        // 登录快照可能早于审核写回，锁定后刷新两个键再判断本次是否换图。
        UserAccountDO current = accounts.lockImages(account.getUserId());
        if (current == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "用户不存在");
        }
        account.setAvatarKey(current.getAvatarKey());
        account.setBackgroundKey(current.getBackgroundKey());
        List<Long> reviewIds = new ArrayList<>();
        applyImage(account, ImageScene.AVATAR, command.avatarKey(), "头像不正确", reviewIds);
        applyImage(account, ImageScene.BACKGROUND, command.backgroundKey(), "背景图不正确", reviewIds);
        // 资料与换图申请提交后才允许执行审核。
        mediaReviews.runMachine(reviewIds);
    }

    /**
     * 不传则保留当前申请。传空串则清掉已公开的图，并取消审核中的变更。
     */
    private void applyImage(UserAccountDO account, ImageScene scene, String requested, String message, List<Long> reviewIds) {
        String published = scene == ImageScene.AVATAR ? account.getAvatarKey() : account.getBackgroundKey();
        // 未传图片或回传当前展示键时，不取消待审申请，也不把运营默认图当成用户上传图。
        if (requested == null || (!requested.isBlank() && requested.strip().equals(published))) {
            return;
        }
        String submitted = mediaChanges.submittedKey(account.getUserId(), scene, published);
        String next = ProfileImages.resolve(submitted, requested);
        // 键没变就不动审核单，避免同一张图被重复提交。
        if (!ProfileImages.changed(submitted, next)) {
            return;
        }
        // 空串是清图：公开键抹掉，进行中的审核也取消，防止审核回调恢复原图。
        if (next == null) {
            writePublished(account, scene, null);
            mediaChanges.cancelOpen(account.getUserId(), scene);
            return;
        }
        MediaResourceDO resource = requireImage(scene, next, message);
        // 同一事务内绑定审核单并切换默认图，机审仅在提交成功后执行。
        long reviewId = mediaReviews.open(resource);
        mediaChanges.submit(account.getUserId(), scene, resource, published, reviewId);
        writePublished(account, scene, userSettings.defaultImage(scene, account.getGender()));
        reviewIds.add(reviewId);
    }

    /** 校验上传场景和存储记录，是否可领取由审核单创建时的条件更新决定。 */
    private MediaResourceDO requireImage(ImageScene scene, String next, String message) {
        // 对象键前缀必须对上场景，防止把头像键写成背景图。
        if (!scene.matches(next)) {
            throw new BizException(ErrorCode.BAD_REQUEST, message);
        }
        MediaResourceDO resource = mediaResources.find(scene, next);
        // 库里没有这条上传记录，不能拿客户端随便传的键当已上传。
        if (resource == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, message);
        }
        return resource;
    }

    /** 单独写公开键并同步响应对象，清图或无默认图时也要写入空值。 */
    private void writePublished(UserAccountDO account, ImageScene scene, String objectKey) {
        // 账号通用更新不写图片列，避免后续状态更新回写登录时的旧图。
        if (scene == ImageScene.AVATAR) {
            accounts.updateAvatarKey(account.getId(), objectKey);
            account.setAvatarKey(objectKey);
            return;
        }
        accounts.updateBackgroundKey(account.getId(), objectKey);
        account.setBackgroundKey(objectKey);
    }

    /**
     * 性别必填，只接受男、女、不愿透露，没有默认值。
     */
    private static String gender(String gender) {
        // 性别没有默认值，不传不能落成某个枚举。
        if (gender == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请选择性别");
        }
        try {
            return Gender.valueOf(gender.strip().toUpperCase()).name();
        } catch (IllegalArgumentException ex) {
            // 男、女、不愿透露以外的值都拒绝，避免把脏字符串写进账号。
            throw new BizException(ErrorCode.BAD_REQUEST, "请选择性别");
        }
    }

    /**
     * 保存账号，并写入本次更新时间。不写 modified 时库里的旧值会被原样写回。
     */
    private void persist(UserAccountDO account) {
        account.setModified(AppClock.now());
        accounts.updateById(account);
    }

    /**
     * 国家选填。用户没填时保留原来的值，填了就必须是启用的二位代码。
     */
    private String country(String requested, String current) {
        // 国家选填。没填就保留原来的值，不能把空串写进国家码。
        if (requested == null || requested.isBlank()) {
            return current;
        }
        String value = requested.strip().toUpperCase();
        // 停用或不存在的国家码不能保存，否则资料页对不上国家列表。
        if (!countryCatalog.enabled(value)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "国家代码不正确");
        }
        return value;
    }

}
