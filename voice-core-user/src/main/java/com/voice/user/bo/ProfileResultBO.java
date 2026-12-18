package com.voice.user.bo;

import com.voice.user.dataobject.UserAccountDO;
import com.voice.user.enums.ProfileOutcome;

/**
 * 完善资料后的账号和结果。
 *
 * @author scx
 */
public record ProfileResultBO(
        /** 保存后的账号。 */
        UserAccountDO account,
        /** 完善资料的结果。未满 18 岁、名额已满时资料已保存，状态仍是未完成。 */
        ProfileOutcome outcome
) {
}
