package com.voice.user.service.impl;

import com.voice.user.dataobject.MediaReviewRecordDO;
import com.voice.user.enums.HumanReviewStatus;
import com.voice.user.enums.MachineReviewStatus;
import com.voice.user.model.MediaReviewDecision;

import java.util.Optional;

/**
 * 图片审核的生效规则。人工可以先审，也可以覆盖机审的通过和拒绝。
 *
 * @author scx
 */
final class MediaReviewPolicy {
    private MediaReviewPolicy() {
    }

    /** 仅允许对状态合法且尚未人工定案的审核单操作。 */
    static boolean canDecide(MediaReviewRecordDO row) {
        if (row == null || !HumanReviewStatus.PENDING.matches(row.getHumanStatus())) {
            return false;
        }
        // 机审拒绝也保留人工复核机会，未知状态不放行。
        for (MachineReviewStatus status : MachineReviewStatus.values()) {
            if (status.matches(row.getMachineStatus())) {
                return true;
            }
        }
        return false;
    }

    /** 人工已定案时，后到的机器结果只留档，不能再次触发业务写入。 */
    static Optional<MediaReviewDecision> machine(MediaReviewRecordDO row) {
        if (!HumanReviewStatus.PENDING.matches(row.getHumanStatus())) {
            return Optional.empty();
        }
        boolean passed = MachineReviewStatus.PASS.matches(row.getMachineStatus());
        // 尚无明确结论时保持审核中，由各场景按查看人选择图片。
        if (!passed && !MachineReviewStatus.REJECT.matches(row.getMachineStatus())) {
            return Optional.empty();
        }
        return Optional.of(new MediaReviewDecision(row.getId(), row.getResourceId(), passed, row.getObjectKey(), null));
    }

    /**
     * 截断后写入有长度限制的列。空白记成空。
     */
    static String cut(String value, int limit) {
        // 空白不写进有长度限制的列，避免空串和 null 两种空值。
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.strip();
        // 列有长度上限，超长截断，不能让一条过长说明写失败整条审核。
        return text.length() <= limit ? text : text.substring(0, limit);
    }
}
