package com.voice.user.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 业务出站帧，对应 voice.biz_outbox。
 *
 * @author scx
 */
@Data
@TableName("biz_outbox")
public class BizOutboxDO {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 接收人 8 位用户号。 */
    private String userId;
    /** 出站帧 type。 */
    private String messageType;
    /** 发给客户端的帧 JSON。 */
    private String payload;
    /** 发布状态，见 {@link com.voice.user.enums.OutboxStatus}。 */
    private String status;
    /** 写入时间。 */
    private LocalDateTime created;
    /** 发布成功时间。未发布为空。 */
    private LocalDateTime publishedAt;
}
