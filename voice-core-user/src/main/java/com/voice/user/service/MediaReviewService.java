package com.voice.user.service;

import com.voice.common.api.OffsetPage;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.model.MediaReviewItem;

import java.util.List;

/**
 * 资源审核。需要审核的资源先做机器初审，人工复审保持待处理。
 *
 * @author scx
 */
public interface MediaReviewService {
    /**
     * 为这个资源建立审核记录。机器初审尚未执行。
     *
     * @param resource 图片资源
     * @return 审核记录主键
     */
    long open(MediaResourceDO resource);

    /**
     * 登记提交后的机器初审，回滚时不执行。人工待审时机审通过立即展示原图，人工定案后机审仅留档。
     *
     * @param reviewIds 审核记录主键
     */
    void runMachine(List<Long> reviewIds);

    /** 补偿未提交到执行器或租约已经到期的机审任务。 */
    void retryDue();

    /**
     * 分页查询等待人工复审的图片。所有机审状态都可以进。动态图带 momentId。
     *
     * @param page 页码，从 1 开始
     * @param size 每页条数
     * @return 当前页
     */
    OffsetPage<MediaReviewItem> pending(int page, int size);

    /**
     * 人工复审。机器未完成时人工通过也算通过。头像和背景图走换图；动态图只更新该图，不写换图表。
     *
     * @param ids        审核记录主键
     * @param passed     true 通过，false 拒绝
     * @param reviewerId 运营后台账号主键
     * @param message    审核说明，可空
     */
    void decide(List<Long> ids, boolean passed, long reviewerId, String message);
}
