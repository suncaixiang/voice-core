package com.voice.user.im;

import com.voice.user.im.service.impl.ImBlacklistSync;
import com.voice.user.im.service.ImAccountService;
import jakarta.annotation.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import com.voice.user.manager.FixedDelayJobs;
import java.time.Duration;

/**
 * 补注册未成功的声网 IM 用户。业务注册失败不影响 APP 账号。
 *
 * @author scx
 */
public class ImRegisterScheduler {
    /** 声网双向黑名单补偿。 */
    @jakarta.annotation.Resource
    private ImBlacklistSync blacklist;

    /** 补注册日志。 */
    private static final Logger LOG = LoggerFactory.getLogger(ImRegisterScheduler.class);

    /** IM 账号。 */
    @Resource
    private ImAccountService imAccounts;

    /**
     * 每隔一段时间扫 PENDING 和 FAILED。多实例互斥领取批次。
     */
    @Resource
    private FixedDelayJobs jobs;

    /** 服务就绪后注册一次。 */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        jobs.repeat("im-blacklist", Duration.ofSeconds(15), blacklist::flush);
        jobs.repeat("im", Duration.ofSeconds(15), this::flush);
    }

    /** 处理一轮到期任务。 */
    public void flush() {
        try {
            int sent = imAccounts.flushPending();
            // 没有提交账号时不打成功日志，避免十几秒一次刷屏。
            if (sent > 0) {
                LOG.info("im register submitted {}", sent);
            }
        } catch (RuntimeException ex) {
            // 这一轮失败不能停掉调度线程，下一间隔再扫。
            LOG.warn("im register flush failed");
        }
    }
}
