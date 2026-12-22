package com.voice.user.im.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.user.dao.UserAccountMapper;
import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.AccountStatus;
import com.voice.user.enums.AccountType;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

/**
 * 校验私聊目标的用户号和账号状态。
 *
 * @author scx
 */
@Component
public class ImChatSupport {

    /** 业务账号。 */
    @Resource
    private UserAccountMapper users;

    /**
     * 对方 8 位号合法、不是自己，且必须是正常正式账号。注销当不存在。
     * 对方封禁或资料未完成都按不可私聊，不把对方状态暴露给发起者。
     */
    UserAccountDO requireChatTarget(UserAccountDO account, String targetUserId) {
        String userId = requirePublicUserId(targetUserId);
        // 和自己没有会话可建，提前拒绝，不必再查对方状态。
        if (userId.equals(account.getUserId())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不能和自己私聊");
        }
        UserAccountDO target = findTarget(userId);
        // 双方资格确认前不触发补注册，也不向发起人披露对方不可私聊的具体原因。
        if (!AccountType.REGULAR.matches(target.getAccountType()) || !AccountStatus.NORMAL.matches(target.getStatus())) {
            throw new BizException(ErrorCode.TARGET_USER_UNAVAILABLE);
        }
        return target;
    }

    /** 根据展示号查找对方，已注销账号与不存在的账号统一返回未找到。 */
    private UserAccountDO findTarget(String userId) {
        UserAccountDO target = users.getByUserId(userId);
        // 注销账号仍占用户号，对发起者按不存在，避免还能点进已注销的人。
        if (target == null || target.getId() == null || AccountStatus.CANCELLED.matches(target.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND);
        }
        return target;
    }

    /**
     * 必须是 8 位数字展示号。
     */
    private static String requirePublicUserId(String targetUserId) {
        // 空号无法查账号，按参数错误而不是用户不存在。
        if (targetUserId == null || targetUserId.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST);
        }
        String userId = targetUserId.strip();
        // 展示号固定 8 位数字，其它形态一定对不上库里的用户。
        if (userId.length() != 8 || !digits(userId)) {
            throw new BizException(ErrorCode.BAD_REQUEST);
        }
        return userId;
    }

    /**
     * 是否全是数字。
     */
    private static boolean digits(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            // 有一位不是数字就不是展示号，不必看完。
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }
}
