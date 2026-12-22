package com.voice.user.model;

/**
 * 举报证据对象键和上传时识别的媒体类型。
 *
 * @author scx
 */
public record ReportAttachment(
        /** 证据对象键。 */
        String objectKey,
        /** 文件实际类型。 */
        String contentType) implements java.io.Serializable {
}
