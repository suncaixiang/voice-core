package com.voice.user.service;

import com.voice.common.api.PageResult;
import com.voice.user.model.BlacklistMember;
import com.voice.user.model.RelationState;
import java.util.Collection;
import java.util.Set;

/**
 * 个人拉黑和双向互动权限，游客也可以管理自己的名单。
 *
 * @author scx
 */
public interface UserBlacklistService {
    /** 拉黑并同步实际生效的关系。 */
    void add(String actor, String peer);

    /** 解除本人设置的拉黑。 */
    void remove(String actor, String peer);

    /** 本人主动拉黑的用户。 */
    PageResult<BlacklistMember> list(String actor, String cursor, Integer size);

    /** 关系与拉黑按钮使用同一份查询快照。 */
    RelationState state(String actor, String peer);

    /** 双方任意方向拉黑即限制私人访问。 */
    boolean restricted(String actor, String peer);

    /** 批量查当前页受限用户。 */
    Set<String> restrictedUsers(String viewer, Collection<String> ids);

    /** 拒绝向受限对象发起互动。 */
    void requireInteraction(String actor, String peer);

    /** 内容写入事务先按用户号锁定参与者，防止和拉黑交叉执行。 */
    void lockInteraction(String actor, Collection<String> targets);
}
