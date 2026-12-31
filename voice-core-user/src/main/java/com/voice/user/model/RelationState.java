package com.voice.user.model;

import com.voice.user.enums.UserRelationStatus;

/**
 * 同一查询快照下的两个关注方向和拉黑方向。
 *
 * @param following 本人有效关注对方
 * @param followed 对方有效关注本人
 * @param blockedByMe 本人拉黑对方
 * @param blockedByPeer 对方拉黑本人，仅供内部权限计算
 * @author scx
 */
public record RelationState(boolean following, boolean followed, boolean blockedByMe, boolean blockedByPeer) {
    /** 任一方发起拉黑均禁止直接互动。 */
    public boolean restricted() {
        return blockedByMe || blockedByPeer;
    }

    /** 输出原有的四种关系码，不暴露被冻结的关系。 */
    public UserRelationStatus relation() {
        return restricted() ? UserRelationStatus.NONE : UserRelationStatus.of(following, followed);
    }
}
