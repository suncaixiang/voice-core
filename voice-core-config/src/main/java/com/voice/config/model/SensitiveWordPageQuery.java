package com.voice.config.model;

import lombok.Data;

/**
 * 屏蔽词列表的数据库筛选条件。页码由 MyBatis-Plus 的 Page 携带。
 *
 * @author scx
 */
@Data
public class SensitiveWordPageQuery {
    /** 屏蔽词，已去掉 LIKE 通配符。空表示不筛选。 */
    private String word;
    /** ARABIC 或 ENGLISH。空表示不筛选。 */
    private String wordType;
}
