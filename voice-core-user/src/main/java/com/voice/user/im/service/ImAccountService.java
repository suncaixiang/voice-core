package com.voice.user.im.service;

import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.im.model.ImCredential;
import com.voice.user.im.model.ImProfileView;

import java.util.List;

/**
 * 声网 IM 账号注册、凭证、私聊权限和生命周期。聊天记录不落本库。
 *
 * @author scx
 */
public interface ImAccountService {
    /**
     * 业务账号刚创建时写入 PENDING。提交后再调声网。重复插入忽略。
     *
     * @param userId user_account.id
     */
    void enqueue(String userId);

    /**
     * 扫一批 PENDING/FAILED 再注册。REST 不在事务里。
     *
     * @return 本轮成功投递到注册队列的数量
     */
    int flushPending();

    /**
     * 给当前登录账号签发 User Token。未注册时先兜底注册。
     *
     * @param account 当前账号
     * @return App ID、username、Token 和过期毫秒时间
     */
    ImCredential credential(UserAccountDO account);

    /**
     * 按 8 位展示号取聊天资料。注销的不要。不给对方现场注册 IM。
     *
     * @param publicUserIds 8 位号，最多 50 个
     * @return 仍可展示的账号
     */
    List<ImProfileView> profiles(List<String> publicUserIds);

    /**
     * 当前账号是否可以和对方开私聊。双方都必须是 NORMAL。允许时保证双方已在声网注册。不允许抛业务错误。
     *
     * @param account      当前登录账号
     * @param targetUserId 对方 8 位展示号
     */
    void chatPermission(UserAccountDO account, String targetUserId);

    /**
     * 没有本地行就插入再向声网注册。已 REGISTERED 则跳过。
     *
     * @param userId user_account.id
     */
    void ensureRegistered(String userId);

    /**
     * 强制声网连接下线。失败只记日志。
     */
    void disconnectQuietly(String userId);

    /**
     * 注销后删声网用户和本地行。失败只记日志。
     */
    void removeQuietly(String userId);

    /**
     * 封禁时停用声网登录。后台还没有写 BANNED 的入口，先留着。
     */
    void deactivateQuietly(String userId);
}
