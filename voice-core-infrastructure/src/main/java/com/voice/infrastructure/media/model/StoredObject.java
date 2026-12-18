package com.voice.infrastructure.media.model;

import lombok.EqualsAndHashCode;
import com.voice.common.bean.AbstractObject;
import lombok.Data;

/**
 * 已写入对象存储的结果。普通文件和未公开图片没有公开地址。
 *
 * @author scx
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class StoredObject extends AbstractObject {
    /** 服务端生成的对象键。 */
    private String objectKey = "";
    /** 按文件内容识别出的类型。 */
    private String contentType = "";
    /** CloudFront 地址。 */
    private String url = "";
}
