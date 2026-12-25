package com.voice.room.util;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomStatus;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;

/**
 * 房间业务共用的账号和房间校验。关注走这一套。
 *
 * @author scx
 */
public final class RoomLookups {
    private RoomLookups() {
    }

    /**
     * 登录用户号不能空。空号不去查库。
     *
     * @param userId 8 位用户号
     * @return 去掉首尾空格后的用户号
     */
    public static String requireUserId(String userId) {
        // 没有登录态时不去查库，空号也按未登录拒绝。
        if (userId == null || userId.isBlank()) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return userId.strip();
    }

    /**
     * 锁定登录账号直到关系写入完成，防止注销清理结束后又新增关系。
     *
     * @param accounts 账号
     * @param userId   8 位用户号
     * @return 账号
     */
    public static UserAccountDO lockAccount(UserAccountMapper accounts, String userId) {
        String id = requireUserId(userId);
        UserAccountDO account = accounts.lockRelationAccount(id);
        // 会话里的用户号对不上账号时同样按未登录，不暴露账号是否存在。
        if (account == null || AccountStatus.CANCELLED.matches(account.getStatus())) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return account;
    }

    /**
     * 房间必须存在且未解散。
     *
     * @param rooms  房间资料
     * @param roomNo 7 位房间号
     * @return 未解散的房间
     */
    public static RoomInfoDO requireActiveRoom(RoomInfoMapper rooms, String roomNo) {
        RoomFilters.requireText(roomNo);
        RoomInfoDO room = rooms.getByRoomNo(roomNo.strip());
        // 已解散和从未存在对外都是房间不存在，避免客户端区分这两种状态。
        if (room == null || !RoomStatus.ACTIVE.matches(room.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间不存在");
        }
        return room;
    }
}
