package com.voice.room.service.impl;

import com.voice.common.api.CursorPages;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.CursorCodec;
import com.voice.room.enums.RoomOperationType;
import com.voice.room.model.RoomMemberListView;
import com.voice.room.model.RoomMemberPageView;
import com.voice.room.model.RoomMemberView;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.service.RoomMemberService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/**
 * 查询房间在线成员并按管理权限踢出指定会话。
 *
 * @author scx
 */
@Service
public class RoomMemberServiceImpl implements RoomMemberService {
    /** 以纪元为起点，在游标时间位保存名单版本。 */
    private static final LocalDateTime OFFSET_EPOCH =
            LocalDateTime.ofInstant(Instant.EPOCH, ZoneOffset.ofHours(3));

    /** 管理员写入与缓存回填复用同一房间锁。 */
    @Resource
    private RoomMemberSnapshot snapshot;
    /** 成员和管理员名单。 */
    @Resource
    private RoomRoster roster;
    /** 成员名单和管理员名单共用的公开资料装配。 */
    @Resource
    private RoomMemberProfiles profiles;
    /** 在同一把房间行锁下核对双方权限。 */
    @Resource
    private RoomAccessPolicy access;
    /** 房间管理操作记录。 */
    @Resource
    private RoomOperationLogService history;
    /** 清理指定会话并通知客户端退出语音。 */
    @Resource
    private RoomRemovalService removals;

    /** 踢出仅影响本次会话和后续准入，保留管理员关系。 */
    @Override
    @Transactional(transactionManager = "userTransactionManager")
    public void kick(RoomSessionCommand operator, String targetUserId) {
        var room = access.lockManagedRoom(operator);
        String sid = access.requireKickSession(room, operator.userId(), targetUserId);
        // 先登记操作，避免日志写入失败时已经退房。脚本拒绝旧会话时事务回滚。
        history.record(room, operator.userId(), RoomOperationType.KICK, null, Map.of("userId", targetUserId));
        removals.kick(operator, targetUserId, sid);
    }

    @Override
    public RoomMemberPageView list(String roomNo, String cursor, Integer size) {
        int pageSize = CursorPages.size(size);
        // 多取一条判断有没有下一页。偏移来自游标主键。
        CursorCodec.Cursor decoded = CursorPages.decode(cursor);
        long offset = offsetOf(decoded);
        RoomMemberListView raw = snapshot.read(roomNo, () -> roster.members(roomNo, offset, CursorPages.fetchSize(pageSize)));
        // 进退房或角色变化会改变排序，旧偏移不能用于新快照。
        if (decoded != null && decoded.millis() != raw.memberVersion()) {
            throw new BizException(ErrorCode.ROOM_LIST_CHANGED);
        }
        // 额外的一行只判断下一页，无需读取其用户资料。
        List<RoomMemberView> fetched = raw.list();
        List<RoomMemberView> items = CursorPages.pageRows(fetched, pageSize);
        return new RoomMemberPageView(raw.version(), profiles.load(items), nextOffsetCursor(raw.memberVersion(), offset, pageSize, fetched.size()));
    }

    /**
     * 时间位保存版本，编号位保存偏移。
     */
    private static long offsetOf(CursorCodec.Cursor decoded) {
        if (decoded == null) {
            return 0L;
        }
        // 限制偏移范围，避免超大偏移超出有序集合排名范围。
        if (decoded.millis() < 0L || decoded.id() < 0L || decoded.id() > Integer.MAX_VALUE) {
            throw new BizException(ErrorCode.BAD_REQUEST, "分页游标不正确");
        }
        return decoded.id();
    }

    /**
     * 还有下一页时，下一游标的主键是本页结束后的偏移。
     */
    private static String nextOffsetCursor(long version, long offset, int pageSize, int fetched) {
        if (fetched <= pageSize) {
            return null;
        }
        return CursorCodec.encode(OFFSET_EPOCH.plus(version, java.time.temporal.ChronoUnit.MILLIS), offset + pageSize);
    }
}
