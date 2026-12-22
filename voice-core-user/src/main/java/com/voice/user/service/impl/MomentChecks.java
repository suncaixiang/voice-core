package com.voice.user.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.dataobject.UserMomentDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;

/**
 * 统一动态和评论复核后的缺失、注销与计数冲突语义。
 *
 * @author scx
 */
final class MomentChecks {
    private MomentChecks() {
    }

    /**
     * 没有这条记录时拒绝。
     */
    static UserMomentDO existing(UserMomentDO row) {
        // 没有这条记录和已删除不同，这里只挡主键不存在。
        if (row == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "动态不存在");
        }
        return row;
    }

    /**
     * 仍可使用的账号。已注销按不存在处理。
     */
    static UserAccountDO author(UserAccountDO account) {
        // 注销账号仍占用户号，对外按用户不存在。
        if (account == null || AccountStatus.CANCELLED.matches(account.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "用户不存在");
        }
        return account;
    }

    /** 发布、点赞和评论要求正式账号，读取作者资料不使用该限制。 */
    static UserAccountDO requireOperator(UserAccountDO account) {
        // 沿用作者缺失或已注销的错误语义，复用写入时的账号查询。
        UserAccountDO operator = author(account);
        if (!AccountType.REGULAR.matches(operator.getAccountType())) {
            throw new BizException(ErrorCode.GUEST_RESTRICTED);
        }
        return operator;
    }

    /** 互动过程中动态已删除时，关联点赞或评论也要随事务回滚。 */
    static void countChanged(int changed) {
        if (changed != 1) {
            throw new BizException(ErrorCode.NOT_FOUND, "动态不存在");
        }
    }
}
