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

    /** 在建房事务中先锁定并校验房主，后续按入口的建房规则查询已有房间。 */
    static UserAccountDO requireOwner(UserAccountMapper accounts, CreateRoomCommand command) {
        if (command == null) {
            throw new BizException(ErrorCode.BAD_REQUEST);
        }
        UserAccountDO owner = accounts.lockRoomOwner(RoomLookups.requireUserId(command.getOwnerUserId()));
        if (owner == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        // 游客、封禁和资料未完成不能当房主，避免未完成资料建出公开房间。
        if (!AccountType.REGULAR.matches(owner.getAccountType()) || !AccountStatus.NORMAL.matches(owner.getStatus())) {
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
