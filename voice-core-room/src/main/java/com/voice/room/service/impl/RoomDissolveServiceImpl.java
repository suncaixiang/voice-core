package com.voice.room.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.common.api.OffsetPage;
import com.voice.common.api.PageQuery;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dao.RoomDissolveRequestMapper;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.dataobject.RoomDissolveRequestDO;
import com.voice.room.enums.RoomDissolveReviewStatus;
import com.voice.room.enums.RoomOperationType;
import com.voice.room.enums.RoomStatus;
import com.voice.room.model.RoomDissolveQuery;
import com.voice.room.model.RoomDissolveView;
import com.voice.room.model.command.RoomDissolveReviewCommand;
import com.voice.room.model.command.RoomSessionCommand;
import com.voice.room.service.RoomDissolveService;
import com.voice.room.service.RoomLifecycleService;
import jakarta.annotation.Resource;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 房主申请解散及人工、到期审核，所有写入先锁房间再更新申请。
 *
 * @author scx
 */
@Slf4j
@Service
public class RoomDissolveServiceImpl implements RoomDissolveService {
    /** 房间主表。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 有效房间行锁。 */
    @Resource
    private RoomMemberSnapshot snapshot;
    /** 房主会话复核。 */
    @Resource
    private RoomAccessPolicy access;
    /** 解散申请。 */
    @Resource
    private RoomDissolveRequestMapper requests;
    /** 正式解散及成员清理。 */
    @Resource
    private RoomLifecycleService lifecycle;
    /** 房间操作记录。 */
    @Resource
    private RoomOperationLogService history;
    /** 每条到期申请单独提交，避免批量持有房间锁。 */
    @Resource(name = "userTransactionManager")
    private PlatformTransactionManager userTransactionManager;

    /** 提交时复核当前房主和在房会话，房间保持正常使用。 */
    @Override
    @Transactional(transactionManager = "userTransactionManager")
    public void apply(RoomSessionCommand operator) {
        var room = snapshot.lock(operator.roomNo());
        RoomAccessPolicy.requireOwner(room, operator.userId());
        access.verifyOwner(operator);
        // 已到期但尚未处理的申请也不能被新申请覆盖。
        if (requests.pendingId(operator.roomNo()) != null) {
            throw new BizException(ErrorCode.CONFLICT, "已有待审核的解散申请");
        }
        var request = new RoomDissolveRequestDO();
        request.setRoomNo(operator.roomNo());
        request.setApplicantUserId(operator.userId());
        requests.insert(request);
        history.record(room, operator.userId(), RoomOperationType.DISSOLVE_APPLY, null,
                Map.of("requestId", request.getId()));
    }

    /** 后台按页查询申请及最近处理信息。 */
    @Override
    public OffsetPage<RoomDissolveView> page(RoomDissolveQuery query) {
        int page = PageQuery.page(query.getPage());
        int size = PageQuery.size(query.getSize());
        var result = requests.page(new Page<>(page, size), query);
        return new OffsetPage<>(result.getRecords(), result.getTotal(), page, size);
    }

    /** 人工审核只允许通过和拒绝，旧申请不能影响重新提交的申请。 */
    @Override
    @Transactional(transactionManager = "userTransactionManager")
    public void review(RoomDissolveReviewCommand command) {
        RoomOperationType operation = command.reviewStatus().manualOperation();
        String roomNo = requests.roomNo(command.id());
        if (roomNo == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "解散申请不存在");
        }
        // 取得房间行锁后再由数据库判断是否仍在人工审核期限内。
        var room = rooms.lock(roomNo);
        if (room == null || !RoomStatus.ACTIVE.matches(room.getStatus()) || requests.review(command) != 1) {
            throw new BizException(ErrorCode.CONFLICT, "申请已处理或已到期，请刷新后重试");
        }
        var data = Map.of("requestId", command.id());
        history.admin(roomNo, command.reviewerId(), operation, data);
        if (command.reviewStatus() == RoomDissolveReviewStatus.APPROVED) {
            lifecycle.close(roomNo);
            history.admin(roomNo, command.reviewerId(), RoomOperationType.DISSOLVE, data);
        }
    }

    /** 各节点可同时扫描，单条失败回滚后留给下一轮处理。 */
    @Override
    public void processExpired() {
        var transactions = new TransactionTemplate(userTransactionManager);
        transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        for (var request : requests.due()) {
            try {
                transactions.executeWithoutResult(tx -> autoApprove(request));
            } catch (RuntimeException ex) {
                log.warn("自动解散失败，等待重试 requestId={}", request.getId(), ex);
            }
        }
    }

    /** 等待房间行锁期间可能已由其他节点或运营关闭，重复执行时跳过。 */
    private void autoApprove(RoomDissolveRequestDO request) {
        String roomNo = request.getRoomNo();
        var room = rooms.lock(roomNo);
        if (room == null || !RoomStatus.ACTIVE.matches(room.getStatus())
                || requests.autoApprove(request.getId(), RoomDissolveReviewStatus.AUTO_APPROVED.getSystemRemark()) != 1) {
            return;
        }
        var data = Map.of("requestId", request.getId());
        history.system(roomNo, RoomOperationType.DISSOLVE_APPROVE, data);
        lifecycle.close(roomNo);
        history.system(roomNo, RoomOperationType.DISSOLVE, data);
    }
}
