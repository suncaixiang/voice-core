package com.voice.user.service;

import com.voice.user.model.ReportSnapshot;

/**
 * 由房间模块提供举报所需的公开资料，隔离房间库表。
 *
 * @author scx
 */
public interface RoomReportSnapshotProvider {
    /** 仅核实资料卡和公屏关联的房间，避免加载无关封面。 */
    void requireActive(String roomNo);

    /** 取得房间菜单举报所需的资料及可展示封面。 */
    ReportSnapshot snapshot(String roomNo);
}
