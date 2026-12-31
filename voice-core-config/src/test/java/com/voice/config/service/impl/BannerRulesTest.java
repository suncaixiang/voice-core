package com.voice.config.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.config.dataobject.BannerDO;
import com.voice.config.model.BannerItem;
import com.voice.config.model.command.BannerCommand;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Banner 保存校验和生效时间。
 *
 * @author scx
 */
class BannerRulesTest {
    private static final String IMAGE = "admin/20261208/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.png";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 12, 0);

    /** 各展示位都可配置外链，房间页也无需填写内部页面或房间号。 */
    @ParameterizedTest
    @CsvSource({"home, HOME", "discover, DISCOVER", "room, ROOM"})
    void externalLinkStoresHttpsAndNoPage(String placement, String expected) {
        BannerCommand command = base();
        command.setPlacement(placement);
        command.setJumpType("external");
        command.setJumpTarget(" https://1.1.1.1/a ");
        BannerDO row = BannerRules.normalize(command, id -> {
            throw new AssertionError(id);
        });
        assertEquals(expected, row.getPlacement());
        assertEquals("EXTERNAL", row.getJumpType());
        assertNull(row.getPageCode());
        assertEquals("https://1.1.1.1/a", row.getJumpTarget());
    }

    /** 个人主页是内部跳转目标，不能用作展示位置。 */
    @Test
    void rejectsUnknownPlacement() {
        BannerCommand command = base();
        command.setPlacement("PROFILE");
        BizException error = reject(command);
        assertEquals(ErrorCode.BAD_REQUEST, error.errorCode());
        assertEquals("位置不正确", error.getMessage());
    }

    @Test
    void embeddedPageCodeIsRejected() {
        BannerCommand command = base();
        command.setJumpType("EMBEDDED_H5");
        command.setPageCode("ROOM");
        command.setJumpTarget("https://1.1.1.1/h5");
        BizException ex = assertThrows(BizException.class, () -> BannerRules.normalize(command, id -> true));
        assertEquals("这个跳转方式不能填写页面", ex.getMessage());
    }

    @Test
    void privateAndPlainHttpAreRejected() {
        BannerCommand command = base();
        command.setJumpTarget("http://1.1.1.1/a");
        assertEquals("跳转地址不正确", reject(command).getMessage());
        command.setJumpTarget("https://10.0.0.8/a");
        assertEquals("跳转地址不正确", reject(command).getMessage());
        command.setJumpTarget("https://169.254.169.254/");
        assertEquals("跳转地址不正确", reject(command).getMessage());
    }

    @Test
    void roomKeepsTheRoomNumber() {
        BannerCommand command = base();
        command.setJumpType("INTERNAL");
        command.setPageCode("room");
        command.setJumpTarget(" 1001 ");
        BannerDO row = BannerRules.normalize(command, id -> {
            throw new AssertionError(id);
        });
        assertEquals("INTERNAL", row.getJumpType());
        assertEquals("ROOM", row.getPageCode());
        assertEquals("1001", row.getJumpTarget());
    }

    @Test
    void roomWithoutNumberIsRejected() {
        BannerCommand command = base();
        command.setJumpType("INTERNAL");
        command.setPageCode("ROOM");
        command.setJumpTarget(" ");
        assertEquals("房间号不能为空", reject(command).getMessage());
        command.setJumpTarget("123456789012345678901234567890123");
        assertEquals("房间号最长 32 个字符", reject(command).getMessage());
    }

    @Test
    void internalPageIsRequired() {
        BannerCommand command = base();
        command.setJumpType("INTERNAL");
        command.setJumpTarget("1001");
        assertEquals("请选择内部页面", reject(command).getMessage());
        command.setPageCode("IMAGE");
        assertEquals("页面编码不正确", reject(command).getMessage());
    }

    @Test
    void profileRequiresAUsableUserId() {
        BannerCommand command = base();
        command.setJumpType("INTERNAL");
        command.setPageCode("PROFILE");
        command.setJumpTarget("1234567");
        assertEquals("用户号不正确", reject(command).getMessage());
        command.setJumpTarget("12345678");
        BizException missing = assertThrows(BizException.class, () -> BannerRules.normalize(command, id -> false));
        assertEquals(ErrorCode.BAD_REQUEST, missing.errorCode());
        assertEquals("用户不存在或已注销", missing.getMessage());
        BannerDO row = BannerRules.normalize(command, "12345678"::equals);
        assertEquals("PROFILE", row.getPageCode());
        assertEquals("12345678", row.getJumpTarget());
    }

    @Test
    void flagImageAndBlankImageAreRejected() {
        BannerCommand command = base();
        command.setImageKey(" ");
        assertEquals("请上传 Banner 图", reject(command).getMessage());
        command.setImageKey("flag/20261208/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.png");
        assertEquals("Banner 图片不正确", reject(command).getMessage());
    }

    @Test
    void endMustBeAfterStart() {
        BannerCommand command = base();
        command.setStartAt(NOW);
        command.setEndAt(NOW);
        assertEquals("结束时间必须晚于开始时间", reject(command).getMessage());
    }

    @Test
    void omittedImageAndTargetKeepTheStoredValues() {
        BannerDO current = new BannerDO();
        current.setImageKey(IMAGE);
        current.setJumpTarget("https://1.1.1.1/old");
        BannerCommand command = base();
        command.setImageKey(" ");
        command.setJumpTarget(null);
        BannerRules.keepOmitted(command, current);
        assertEquals(IMAGE, command.getImageKey());
        assertEquals("https://1.1.1.1/old", command.getJumpTarget());
    }

    @Test
    void windowUsesStartInclusiveAndEndExclusive() {
        assertTrue(BannerWindow.open(null, null, NOW));
        assertTrue(BannerWindow.open(NOW, null, NOW));
        assertFalse(BannerWindow.open(NOW.plusMinutes(1), null, NOW));
        assertFalse(BannerWindow.open(null, NOW, NOW));
        assertTrue(BannerWindow.open(NOW.minusHours(1), NOW.plusMinutes(1), NOW));
        BannerItem later = new BannerItem();
        later.setStartAt(NOW.plusHours(1));
        BannerItem open = new BannerItem();
        open.setId(2L);
        assertEquals(List.of(open), BannerWindow.keep(List.of(later, open), NOW));
    }

    private static BizException reject(BannerCommand command) {
        return assertThrows(BizException.class, () -> BannerRules.normalize(command, id -> true));
    }

    private static BannerCommand base() {
        BannerCommand command = new BannerCommand();
        command.setPlacement("home");
        command.setTitle(" 首页 ");
        command.setImageKey(IMAGE);
        command.setJumpType("EXTERNAL");
        command.setJumpTarget("https://1.1.1.1/a");
        command.setEnabled(1);
        command.setSort(0);
        return command;
    }
}
