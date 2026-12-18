package com.voice.user.model;

import com.voice.common.api.PageResult;
import com.voice.user.enums.RedDotType;
import lombok.Data;

/**
 * 本人名单页。先读红点再查列表，成功不自动已读。
 *
 * @author scx
 */
@Data
public class RelationListResult {
    /** 当前页。 */
    private PageResult<RelationMember> page;
    /** 这一类名单的红点快照。 */
    private RedDotSnapshot redDot;

    /**
     * 带上这一类红点。
     */
    public static RelationListResult of(PageResult<RelationMember> page, RedDotSnapshot redDot) {
        RelationListResult result = new RelationListResult();
        result.setPage(page);
        result.setRedDot(redDot);
        return result;
    }

    /**
     * 这一页对应的红点类型。
     */
    public RedDotType type() {
        return redDot == null ? null : redDot.getType();
    }
}
