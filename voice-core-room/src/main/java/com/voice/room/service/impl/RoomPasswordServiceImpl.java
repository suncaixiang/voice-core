package com.voice.room.service.impl;

import com.voice.room.service.RoomPasswordService;
import com.voice.common.text.AppClock;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomAccessType;
import com.voice.room.model.command.RoomSessionCommand;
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
    /** 业务准入和敏感写入前的身份复核。 */
    @Resource
    private RoomAccessPolicy access;
    /** 保存准入方式和密码摘要。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 管理员写入与缓存回填共用房间行锁。 */
    @Resource
    private TransactionTemplate transactions;
    /** 在线状态和管理员缓存。 */
    @Resource
    private RoomMemberStore store;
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
            if (type == RoomAccessType.OPEN && type.matches(row.getAccessType())) {
                return;
            }
            String hash = type == RoomAccessType.OPEN ? null
                    : passwords.hash(roomNo, password);
            if (rooms.changePassword(roomNo, type.name(), hash, AppClock.now()) != 1) {
                throw new BizException(ErrorCode.NOT_FOUND);
            }
            // 密码摘要只存数据库。切换准入方式后，回填请求会等待本事务释放行锁。
            if (!type.matches(row.getAccessType())) {
                store.invalidateAccess(roomNo);
            }
        });
    }
}
