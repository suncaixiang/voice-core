package com.voice.room.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.room.dao.RoomInfoMapper;
import com.voice.room.enums.RoomStatus;
import com.voice.room.service.RoomSettingService;
import com.voice.room.util.RoomViews;
import com.voice.user.model.ReportSnapshot;
import com.voice.user.service.MediaResourceService;
import com.voice.user.service.RoomReportSnapshotProvider;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import java.util.List;

/**
 * 举报关联的房间及公开资料，沿用客户端封面展示规则。
 *
 * @author scx
 */
@Service
public class RoomReportSnapshotProviderImpl implements RoomReportSnapshotProvider {
    /** 房间资料。 */
    @Resource
    private RoomInfoMapper rooms;
    /** 获取公开的封面资源。 */
    @Resource
    private MediaResourceService resources;
    /** 未通过审核的封面按房间设置展示。 */
    @Resource
    private RoomSettingService settings;

    @Override
    public void requireActive(String roomNo) {
        if (!rooms.active(roomNo)) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间不存在");
        }
    }

    @Override
    public ReportSnapshot snapshot(String roomNo) {
        var room = rooms.getByRoomNo(roomNo);
        if (room == null || !RoomStatus.ACTIVE.matches(room.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "房间不存在");
        }
        // 只保留公开字段，密码、原始待审封面及内部状态不得进入快照。
        var view = RoomViews.forApp(resources, settings, List.of(room)).getFirst();
        var result = new ReportSnapshot();
        result.setOrigin(ReportSnapshot.Origin.SERVER);
        result.setRoomNo(view.getRoomNo());
        result.setOwnerUserId(view.getOwnerUserId());
        result.setName(view.getRoomName());
        result.setCoverKey(view.getCoverKey());
        result.setIntroduction(view.getIntroduction());
        result.setAnnouncement(view.getAnnouncement());
        return result;
    }
}
