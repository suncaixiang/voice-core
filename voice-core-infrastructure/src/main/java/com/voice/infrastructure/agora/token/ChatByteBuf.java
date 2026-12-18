package com.voice.infrastructure.agora.token;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

/**
 * 声网 Token007 小端打包。只给 Chat Token 用。
 *
 * @author scx
 */
final class ChatByteBuf {
    /** 初始容量。 */
    private static final int INITIAL = 1024;
    /** 小端缓冲。 */
    private ByteBuffer buffer = ByteBuffer.allocate(INITIAL).order(ByteOrder.LITTLE_ENDIAN);

    /**
     * 已写入的字节。
     */
    byte[] asBytes() {
        byte[] out = new byte[buffer.position()];
        buffer.rewind();
        buffer.get(out, 0, out.length);
        return out;
    }

    /**
     * 写入 16 位整数。
     */
    ChatByteBuf putShort(short value) {
        ensure(Short.BYTES);
        buffer.putShort(value);
        return this;
    }

    /**
     * 写入 32 位整数。
     */
    ChatByteBuf putInt(int value) {
        ensure(Integer.BYTES);
        buffer.putInt(value);
        return this;
    }

    /**
     * 先写长度再写内容。
     */
    ChatByteBuf putBytes(byte[] value) {
        putShort((short) value.length);
        ensure(value.length);
        buffer.put(value);
        return this;
    }

    /**
     * 原样追加字节，不写长度。
     */
    ChatByteBuf copy(byte[] value) {
        ensure(value.length);
        buffer.put(value);
        return this;
    }

    /**
     * 按 UTF-8 写入字符串。
     */
    ChatByteBuf putString(String value) {
        return putBytes(value.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 写入权限表。
     */
    ChatByteBuf putIntMap(TreeMap<Short, Integer> values) {
        putShort((short) values.size());
        // 声网按键排序读权限表，TreeMap 的顺序必须原样写进载荷。
        for (Map.Entry<Short, Integer> pair : values.entrySet()) {
            putShort(pair.getKey());
            putInt(pair.getValue());
        }
        return this;
    }

    private void ensure(int extra) {
        int required = buffer.position() + extra;
        // 剩余空间够就地写，避免每次追加都复制整段 Token。
        if (required <= buffer.capacity()) {
            return;
        }
        int capacity = buffer.capacity();
        // 按倍扩容，签名和载荷一起写入时不会反复搬移。
        while (capacity < required) {
            capacity *= 2;
        }
        ByteBuffer expanded = ByteBuffer.allocate(capacity).order(ByteOrder.LITTLE_ENDIAN);
        buffer.flip();
        expanded.put(buffer);
        buffer = expanded;
    }
}
