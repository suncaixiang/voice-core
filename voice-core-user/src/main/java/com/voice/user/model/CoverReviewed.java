package com.voice.user.model;


/**
 * 房间封面审核状态变化，供房间模块核对当前引用。
 *
 * @author scx
 */
public record CoverReviewed(
        /** 封面对象键。 */
        String key,
        /** 审核前状态。 */
        String previous,
        /** 最新状态。 */
        String current,
        /** 人工改判时的后台账号，机审为空。 */
        Long reviewerId) {
}
