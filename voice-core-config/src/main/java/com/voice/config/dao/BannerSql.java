package com.voice.config.dao;

/**
 * Banner 列表的筛选片段。接口上不能放常量，所以放在这个类里。
 *
 * @author scx
 */
final class BannerSql {
    /** 列表筛选。空条件不加进 SQL。 */
    static final String FILTER = """
            <where>
            <if test="query.placement != null and query.placement != ''">
              AND placement = #{query.placement}
            </if>
            <if test="query.enabled != null">
              AND enabled = #{query.enabled}
            </if>
            </where>
            """;

    private BannerSql() {
    }
}
