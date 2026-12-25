package com.voice.room.service;

import com.voice.common.api.OffsetPage;
import com.voice.room.model.RoomDissolveQuery;
import com.voice.room.model.RoomDissolveView;
import com.voice.room.model.command.RoomDissolveReviewCommand;
import com.voice.room.model.command.RoomSessionCommand;

/**
 * 房主提交解散申请、运营审核及到期自动处理。
 *
 * @author scx
 */
public interface RoomDissolveService {
    /** 仅登记解散申请，保持房间正常使用。 */
    void apply(RoomSessionCommand operator);

    /** 运营后台查询解散申请。 */
    OffsetPage<RoomDissolveView> page(RoomDissolveQuery query);

    /** 在截止时间前通过或拒绝指定申请。 */
    void review(RoomDissolveReviewCommand command);

    /** 按到期时间逐条处理仍待审核的申请。 */
    void processExpired();
}
