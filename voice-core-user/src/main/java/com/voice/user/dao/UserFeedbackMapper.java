package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.user.dataobject.UserFeedbackDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 用户反馈提交与运营后台查询，反馈记录不依赖审核状态。
 *
 * @author scx
 */
@Mapper
public interface UserFeedbackMapper extends BaseMapper<UserFeedbackDO> {
    /** 按问题类型筛选，最近提交的反馈排在最前。 */
    @Select("""
            <script>
            SELECT id, user_id, issue_type, description, whatsapp, attachments AS attachment_keys,
                   app_version, platform, device_model, os_version, client_language AS `language`, created
            FROM user_feedback
            <if test="issueType != null">WHERE issue_type = #{issueType}</if>
            ORDER BY id DESC
            </script>
            """)
    Page<UserFeedbackDO> page(Page<UserFeedbackDO> page, @Param("issueType") String issueType);
}
