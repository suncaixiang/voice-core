package com.voice.user.dataobject;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.voice.common.bean.AbstractObject;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 统一媒体资源，保存场景、文件信息和审核状态。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
@ToString(onlyExplicitlyIncluded = true)
@TableName("media_resource")
public class MediaResourceDO extends AbstractObject {
    /** 主键。 */
    @TableId(type = IdType.AUTO)
    private Long id;
    /** 场景名。 */
    private String scene;
    /** 对象键。 */
    private String objectKey;
    /** 按文件内容识别出的类型。 */
    private String contentType;
    /** 字节数。 */
    private Integer byteSize;
    /** 资源状态。 */
    private String status;
    /** 上传时间。 */
    private LocalDateTime created;
}
