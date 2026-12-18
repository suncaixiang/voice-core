package com.voice.user.model;

import lombok.Data;

/**
 * 运营后台动态列表查询。
 *
 * @author scx
 */
@Data
public class AdminMomentQuery {
    /** 8 位用户号。空表示不限。 */
    private String userId;
    /** PENDING、COMPLETED、DELETED。空表示不限。 */
    private String status;
    /** 页码，从 1 开始。 */
    private Integer page;
    /** 每页条数。 */
    private Integer size;
}
