package com.voice.config.service.impl;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.config.cache.UserSettingCache;
import com.voice.config.dao.UserSettingMapper;
import com.voice.config.dataobject.UserSettingDO;
import com.voice.config.model.command.UserSettingCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 验证全量保存用户设置时的默认图约束和缓存失效时机。
 *
 * @author scx
 */
class UserSettingServiceImplTest {
    /** 符合运营场景的对象键。 */
    private static final String IMAGE = "admin/20261216/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.png";
    /** 单行用户设置。 */
    private final UserSettingMapper settings = mock(UserSettingMapper.class);
    /** 更新成功后才允许清除的共享缓存。 */
    private final UserSettingCache cache = mock(UserSettingCache.class);
    /** 直接调用业务服务，覆盖绕过 HTTP 校验的内部调用。 */
    private final UserSettingServiceImpl service = new UserSettingServiceImpl();

    /** 模拟已有设置行，允许历史数据中尚未配置默认图。 */
    @BeforeEach
    void prepare() {
        ReflectionTestUtils.setField(service, "settings", settings);
        ReflectionTestUtils.setField(service, "cache", cache);
        when(settings.lockSingleton()).thenReturn(new UserSettingDO());
    }

    /** 任一默认图缺失或只有空白都应拒绝整次保存。 */
    @ParameterizedTest
    @ValueSource(strings = {"defaultBackgroundKey", "defaultMomentKey",
            "defaultAvatarMaleKey", "defaultAvatarFemaleKey", "defaultAvatarUndisclosedKey"})
    void rejectsMissingImageBeforeWriting(String field) {
        UserSettingCommand command = complete();
        // 保持其余八项有效，防止其他字段的校验掩盖被测字段的缺漏。
        for (String value : new String[]{null, "  "}) {
            ReflectionTestUtils.setField(command, field, value);
            BizException error = assertThrows(BizException.class, () -> service.update(command));
            assertEquals(ErrorCode.BAD_REQUEST, error.errorCode());
        }
        verify(settings, never()).update(any());
        verifyNoInteractions(cache);
    }

    /** 完整提交可以补齐历史设置，成功后清除旧缓存。 */
    @Test
    void savesCompleteSettings() {
        when(settings.update(any())).thenReturn(1);
        service.update(complete());
        verify(settings).update(any());
        verify(cache).clear();
    }

    /** 构造所有上限和图片均有效的命令。 */
    private static UserSettingCommand complete() {
        var command = new UserSettingCommand();
        command.setDeviceRegisterLimit(1);
        command.setIpRegisterLimit(2);
        command.setFollowingLimit(1000);
        command.setFriendLimit(500);
        command.setDefaultBackgroundKey(IMAGE);
        command.setDefaultMomentKey(IMAGE);
        command.setDefaultAvatarMaleKey(IMAGE);
        command.setDefaultAvatarFemaleKey(IMAGE);
        command.setDefaultAvatarUndisclosedKey(IMAGE);
        return command;
    }
}
