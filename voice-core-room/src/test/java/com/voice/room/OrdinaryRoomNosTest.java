package com.voice.room;

import com.voice.room.util.OrdinaryRoomNos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 7 位房间号跳过靓号和保留前缀。
 */
class OrdinaryRoomNosTest {
    @Test
    void skipsFancyAndReservedNumbers() {
        assertFalse(OrdinaryRoomNos.ordinary("1111111"));
        assertFalse(OrdinaryRoomNos.ordinary("1234567"));
        assertFalse(OrdinaryRoomNos.ordinary("7654321"));
        assertFalse(OrdinaryRoomNos.ordinary("1212121"));
        assertFalse(OrdinaryRoomNos.ordinary("1000123"));
        assertFalse(OrdinaryRoomNos.ordinary("8888123"));
        assertFalse(OrdinaryRoomNos.ordinary("0123456"));
        assertFalse(OrdinaryRoomNos.ordinary("999999"));
        assertTrue(OrdinaryRoomNos.ordinary("4829173"));
        assertTrue(OrdinaryRoomNos.ordinary("2501846"));
    }
}
