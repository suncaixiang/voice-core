package com.voice.infrastructure.media;

import org.springframework.core.io.InputStreamSource;

/**
 * 对象读写。实现类隔离具体云厂商 SDK。
 *
 * @author scx
 */
interface ObjectStore {
    /** 按已知长度流式写入，重试时重新打开文件，同名对象不能覆盖。 */
    void putStream(String key, InputStreamSource source, long size, String contentType);

    /**
     * 删除对象。对象不存在时忽略。
     *
     * @param key 对象键
     */
    void delete(String key);

    /**
     * 判断对象是否存在。
     *
     * @param key 对象键
     * @return 存在时为 true
     */
    boolean exists(String key);
}
