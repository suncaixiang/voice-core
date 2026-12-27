package com.voice.user.model;

import lombok.Data;

/**
 * 本人关注、粉丝或好友名单的游标分页。
 *
 * @author scx
 */
@Data
public class RelationListQuery {
    /** 当前登录用户 8 位号。 */
    private String userId;
    /** 对方用户号或昵称中包含的关键词。 */
    private String keyword;
    /** 上一页游标。首页为空。 */
    private String cursor;
    /** 每页条数。缺省 20，最大 50。 */
    private Integer size;

    /** 三类名单使用相同的搜索规则，未传或只有空白时保留完整名单。 */
    public void setKeyword(String keyword) {
        this.keyword = keyword == null || keyword.isBlank() ? null : keyword.strip();
    }
}
