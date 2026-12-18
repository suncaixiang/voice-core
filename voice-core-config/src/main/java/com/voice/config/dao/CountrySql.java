package com.voice.config.dao;

/**
 * 国家列表的筛选片段。接口上不能放常量，所以放在这个类里。
 *
 * @author scx
 */
final class CountrySql {
    static final String FILTER = """
            <where>
            <if test="query.name != null and query.name != ''">
              AND name LIKE CONCAT('%', #{query.name}, '%')
            </if>
            <if test="query.alpha2 != null and query.alpha2 != ''">
              AND alpha2 = #{query.alpha2}
            </if>
            <if test="query.dialCode != null and query.dialCode != ''">
              AND dial_code = #{query.dialCode}
            </if>
            <if test="query.enabled != null">
              AND enabled = #{query.enabled}
            </if>
            </where>
            """;

    private CountrySql() {
    }
}
