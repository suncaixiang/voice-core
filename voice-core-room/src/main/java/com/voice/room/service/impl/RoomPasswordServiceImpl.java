package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.AppClock;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomAccessType;
import com.voice.room.enums.RoomInfoField;
import com.voice.room.enums.RoomOperationType;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.service.RoomPasswordService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 房主与管理员设置、修改和取消房间密码。
 *
 * @author scx
 */
@Service
public class RoomPasswordServiceImpl implements RoomPasswordService {
    /** 只推送真正发生变动的公开字段。 */
    @jakarta.annotation.Resource
    private RoomEventPublisher publisher;
    /** 与本次写入同事务保存变更记录 */
    @jakarta.annotation.Resource
    private RoomOperationLogService history;
    /** 业务准入和敏感写入前的身份复核。 */
    @Resource
    private RoomAccessPolicy access;
    /** 保存准入方式和密码摘要。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 管理员写入与缓存回填共用房间行锁。 */
    @Resource
    private TransactionTemplate transactions;
    /** 进房准入方式缓存。 */
    @Resource
    private RoomAccessCache accessCache;
    /** 房间密码摘要计算与校验。 */
    @Resource
    private RoomPasswords passwords;

    /** 设置和修改共用相同的管理权限检查。 */
    @Override
    public void setPassword(RoomSessionCommand operator, String password) {
        changePassword(operator, RoomAccessType.PASSWORD, password);
    }

    /** 取消密码后公开进房，保留未过期的错误记录和锁定。 */
    @Override
    public void removePassword(RoomSessionCommand operator) {
        changePassword(operator, RoomAccessType.OPEN, null);
    }

    /** 持有房间行锁更新密码，仅在准入方式切换时清除准入缓存。 */
    private void changePassword(RoomSessionCommand operator, RoomAccessType type, String password) {
        String roomNo = operator.roomNo();
        transactions.executeWithoutResult(tx -> {
            RoomInfoDO row = access.lockManagedRoom(operator);
            String hash = type == RoomAccessType.OPEN ? null
                    : passwords.hash(roomNo, password);
            if (java.util.Objects.equals(hash, row.getPasswordHash()) && type.matches(row.getAccessType())) {
                return;
            }
            if (rooms.changePassword(roomNo, type.name(), hash, AppClock.now()) != 1) {
                throw new BizException(ErrorCode.NOT_FOUND);
            }
            // 密码摘要只存数据库。切换准入方式后，回填请求会等待本事务释放行锁。
            if (!type.matches(row.getAccessType())) {
                accessCache.invalidateAccess(roomNo);
                RoomOperationType action = type == RoomAccessType.OPEN
                        ? RoomOperationType.REMOVE_PASSWORD : RoomOperationType.SET_PASSWORD;
                history.record(row, operator.userId(), action, null, null);
                publisher.changed(roomNo, RoomInfoField.ACCESS_TYPE);
            } else {
                history.record(row, operator.userId(), RoomOperationType.CHANGE_PASSWORD, null, null);
            }
        });
    }
}
