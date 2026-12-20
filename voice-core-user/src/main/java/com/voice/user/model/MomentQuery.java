package com.voice.user.model;

import lombok.Data;

/**
 * App 动态列表查询。
 *
 * @author scx
 */
@Data
public class MomentQuery {
    /** 个人主页时按作者账号过滤。广场为空。 */
    private String userId;
    /** 当前登录账号。匿名为空，不返回已赞。 */
    private String viewerUserId;
    /** 服务端认证的状态，只用于展示关注按钮。 */
    private String viewerStatus;
    /** 上一页游标。首页为空。 */
    private String cursor;
    /** 每页条数。缺省 20，最大 50。 */
    private Integer size;
}
