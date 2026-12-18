package com.voice.config.model;

import com.voice.common.api.PageParam;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 屏蔽词分页条件。页码从 1 开始。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class SensitiveWordQuery extends PageParam {
    /** 屏蔽词，模糊匹配。空表示不筛选。 */
    private String word;
    /** ARABIC 或 ENGLISH。空表示不筛选。 */
    private String wordType;
}
