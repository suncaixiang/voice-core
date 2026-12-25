package com.voice.user.model;

import com.voice.user.enums.ImageReviewStatus;

/**
 * 当前查看人允许展示的对象键及本人编辑所需信息。
 *
 * @author scx
 */
public record ProfileImageView(
        /** 展示键，可为默认图片或空。 */ String displayKey,
        /** 本人可编辑的图片键，默认图与拒绝图均为空。 */ String objectKey,
        /** 本次提交的生效结论。 */ ImageReviewStatus reviewStatus) {
}
