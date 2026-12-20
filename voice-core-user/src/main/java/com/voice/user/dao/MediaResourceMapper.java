package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.dataobject.MediaResourceDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 媒体资源查询与审核状态更新。
 *
 * @author scx
 */
@Mapper
public interface MediaResourceMapper extends BaseMapper<MediaResourceDO> {
    /** 只允许领取未绑定的上传资源，防止并发提交打开多张有效审核单。 */
    @Update("UPDATE media_resource SET status = 'REVIEWING' WHERE id = #{id} "
            + "AND status = 'UPLOADED' AND scene = #{scene}")
    int startReview(@Param("id") long id, @Param("scene") String scene);

    /** 资源已在当前事务锁定，审核只能写状态列。 */
    @Update("UPDATE media_resource SET status=#{target} WHERE id=#{id} AND status=#{previous}")
    int applyReview(@Param("id") long id, @Param("previous") String previous, @Param("target") String target);

    /** 仅在取消尚未人工定案的换图申请时释放资源，允许用户重新提交。 */
    @Update("UPDATE media_resource SET status = 'UPLOADED' WHERE id = #{id} "
            + "AND scene IN ('AVATAR','BACKGROUND') AND status IN ('REVIEWING','PASSED','REJECTED')")
    int releaseReview(@Param("id") long id);

    /** 审核写回使用当前读，避免同批事务中的旧快照影响状态判断。 */
    @Select("SELECT * FROM media_resource WHERE id = #{id} FOR UPDATE")
    MediaResourceDO lock(@Param("id") long id);

    /**
     * 按场景和对象键查询资源。
     *
     * @param scene     场景名
     * @param objectKey 对象键
     * @return 资源，没有时为空
     */
    @Select("""
            SELECT * FROM media_resource
            WHERE scene = #{scene}
              AND object_key = #{objectKey}
            LIMIT 1
            """)
    MediaResourceDO findByKey(@Param("scene") String scene, @Param("objectKey") String objectKey);

    /**
     * 按场景和一批对象键查询资源。
     *
     * @param scene      场景名
     * @param objectKeys 对象键
     * @return 找到的资源
     */
    @Select("""
            <script>
            SELECT * FROM media_resource
            WHERE scene = #{scene}
              AND object_key IN
            <foreach collection="objectKeys" item="key" open="(" separator="," close=")">#{key}</foreach>
            </script>
            """)
    List<MediaResourceDO> listByKeys(@Param("scene") String scene, @Param("objectKeys") List<String> objectKeys);
}
