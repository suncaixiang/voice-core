package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.model.command.CreateRoomCommand;
import com.voice.room.util.RoomLookups;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;

/**
 * 创建房间时的房主校验。
 *
 * @author scx
 */
final class RoomOwnerSupport {
    private RoomOwnerSupport() {
    }

    /** App 建房时房主就是当前登录人，游客需要专用的操作提示。 */
    static UserAccountDO requireOwner(UserAccountMapper accounts, CreateRoomCommand command) {
        UserAccountDO owner = lockOwner(accounts, command);
        if (!AccountType.REGULAR.matches(owner.getAccountType())) {
            throw new BizException(ErrorCode.GUEST_RESTRICTED);
        }
        return owner;
    }

    /** 运营代建时房主是目标用户，保留原有资格错误。 */
    static UserAccountDO requireOwnerForAdmin(UserAccountMapper accounts, CreateRoomCommand command) {
        UserAccountDO owner = lockOwner(accounts, command);
        if (!AccountType.REGULAR.matches(owner.getAccountType())) {
            throw new BizException(ErrorCode.PROFILE_INCOMPLETE, "资料未完成，不能创建房间");
        }
        return owner;
    }

    /** 在建房事务中锁定房主，两个入口均要求账号状态正常。 */
    private static UserAccountDO lockOwner(UserAccountMapper accounts, CreateRoomCommand command) {
        if (command == null) {
            throw new BizException(ErrorCode.BAD_REQUEST);
        }
        UserAccountDO owner = accounts.lockRoomOwner(RoomLookups.requireUserId(command.getOwnerUserId()));
        if (owner == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        // 锁内核验最新状态，避免用登录快照越过封禁或资料限制。
        if (!AccountStatus.NORMAL.matches(owner.getStatus())) {
            throw new BizException(ErrorCode.PROFILE_INCOMPLETE, "资料未完成，不能创建房间");
        }
        return owner;
    }

    /**
     * 创建时抄房主国家。资料完成的账号必须有国家。
     *
     * @param countryCode 国家 ISO alpha2
     * @return 国家代码
     */
    static String country(String countryCode) {
        // 房间国家从房主抄来，资料完成却没有国家时不能建房。
        if (countryCode == null || countryCode.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "国家不正确");
        }
        return countryCode;
    }
}
