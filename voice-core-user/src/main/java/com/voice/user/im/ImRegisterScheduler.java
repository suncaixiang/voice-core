package com.voice.user.im;

import com.voice.user.im.service.ImAccountService;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 补注册未成功的声网 IM 用户。业务注册失败不影响 APP 账号。
 *
 * @author scx
 */
@Component
public class ImRegisterScheduler {
    /** 补注册日志。 */
    private static final Logger LOG = LoggerFactory.getLogger(ImRegisterScheduler.class);

    /** IM 账号。 */
    @Resource
    private ImAccountService imAccounts;

    /**
     * 每隔一段时间扫 PENDING 和 FAILED。多实例互斥领取批次。
     */
    @Scheduled(fixedDelayString = "PT15S")
    public void flush() {
        try {
            int sent = imAccounts.flushPending();
            // 没有补到账号时不打成功日志，避免十几秒一次刷屏。
            if (sent > 0) {
                LOG.info("im register flushed {}", sent);
            }
        } catch (RuntimeException ex) {
            // 这一轮失败不能停掉调度线程，下一间隔再扫。
            LOG.warn("im register flush failed");
        }
    }
}
