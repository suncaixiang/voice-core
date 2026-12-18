package com.voice.config.dao;

/**
 * 屏蔽词列表和总数共用的筛选条件。
 *
 * @author scx
 */
final class SensitiveWordSql {
    static final String FILTER = """
            WHERE 1 = 1
            <if test="query.word != null and query.word != ''">
              AND word LIKE CONCAT('%', #{query.word}, '%')
            </if>
            <if test="query.wordType != null and query.wordType != ''">
              AND word_type = #{query.wordType}
            </if>
            """;

    private SensitiveWordSql() {
    }
}
