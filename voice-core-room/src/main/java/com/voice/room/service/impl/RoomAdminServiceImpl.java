package com.voice.room.service.impl;

import com.voice.room.service.RoomAdminService;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dao.RoomAdminMapper;
import com.voice.room.dataobject.RoomInfoDO;
import com.voice.room.enums.RoomRole;
import com.voice.room.model.RoomMemberListView;
import com.voice.room.model.RoomMemberPageView;
import com.voice.room.model.command.RoomSessionCommand;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;


/**
 * 管理员名单和任命、撤销。
 *
 * @author scx
 */
@Service
public class RoomAdminServiceImpl implements RoomAdminService {
    /** 业务准入和敏感写入前的身份复核。 */
    @Resource
    private RoomAccessPolicy access;
    /** 管理员写入与缓存回填复用同一房间锁。 */
    @Resource
    private RoomMemberSnapshot snapshot;
    /** 维护房间管理员关系。 */
    @Resource
    private RoomAdminMapper relations;
    /** 管理员写入与缓存回填共用房间行锁。 */
    @Resource
    private TransactionTemplate transactions;
    /** 在线状态和管理员缓存。 */
    @Resource
    private RoomMemberStore store;
    /** 成员名单和管理员名单共用的公开资料装配。 */
    @Resource
    private RoomMemberProfiles profiles;

    @Override
    public RoomMemberPageView admins(String roomNo) {
        // 配置调低后仍要看到全部已有管理员，便于房主移除。
        RoomMemberListView raw = profiles.load(snapshot.read(roomNo, () -> store.admins(roomNo)));
        return new RoomMemberPageView(raw.version(), raw.list(), null);
    }

    @Override
    public void addAdmin(RoomSessionCommand operator, String targetUserId) {
        change(operator, targetUserId, true);
    }

    @Override
    public void removeAdmin(RoomSessionCommand operator, String targetUserId) {
        change(operator, targetUserId, false);
    }

    /**
     * 先失效缓存再提交。回填失败时读请求必须重新取锁，不能沿用旧权限。
     */
    private void change(RoomSessionCommand operator, String targetUserId, boolean add) {
        String roomNo = operator.roomNo();
        String ownerUserId = operator.userId();
        // 同一房间的管理员增删共用房间行锁，避免并发申请同时占用最后一个名额。
        Boolean changed = transactions.execute(tx -> {
            RoomInfoDO row = snapshot.lock(roomNo);
            access.requireAdminChange(row, ownerUserId, targetUserId);
            boolean appointed = relations.isAdmin(roomNo, targetUserId);
            // 幂等：已是管理员再加、不是管理员再删，都不写库。
            if (appointed == add) {
                access.verifyOwner(operator);
                return false;
            }
            if (add) {
                access.checkTarget(roomNo, targetUserId, relations.countAdmins(roomNo));
                relations.add(roomNo, targetUserId, ownerUserId);
            } else {
                relations.remove(roomNo, targetUserId);
            }
            // 等待行锁或写库期间可能切房。提交前重新核验，旧会话抛错回滚。
            access.verifyOwner(operator);
            // 目标可能在事务执行期间离开，取消权限时允许离线。
            if (add && !store.online(roomNo, targetUserId)) {
                throw new BizException(ErrorCode.TARGET_USER_UNAVAILABLE);
            }
            // 缓存先删掉，事务外再回填，避免并发读到半新半旧。
            store.invalidateAdmins(roomNo);
            return true;
        });
        snapshot.loadAdmins(roomNo);
        // 只广播实际发生的身份变化，重复请求不增加房间版本号。
        if (Boolean.TRUE.equals(changed)) {
            store.notifyRole(roomNo, targetUserId, add ? RoomRole.ADMIN : RoomRole.MEMBER);
        }
    }
}
