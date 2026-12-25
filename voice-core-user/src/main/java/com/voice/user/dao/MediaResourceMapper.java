package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.dataobject.MediaResourceDO;
import com.voice.user.model.RoomCoverImage;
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
            + "AND scene IN ('AVATAR','BACKGROUND') AND status = 'REVIEWING'")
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

    /** 封面资源只允许绑定一次。历史封面没有申请行时仍按资源结论展示，旧图被撤回后立即失效。 */
    @Select("""
            <script>
            SELECT r.id AS resource_id, r.object_key, r.status, c.user_id AS submitter, p.object_key AS previous_key
            FROM media_resource r
            LEFT JOIN media_change_request c ON c.resource_id=r.id AND c.scene='ROOM_COVER'
                AND c.object_key=r.object_key AND c.status!='CANCELLED'
            LEFT JOIN media_resource p ON p.object_key=c.previous_key AND p.scene='ROOM_COVER'
                AND p.status='PASSED' AND r.status='REVIEWING'
            WHERE r.scene='ROOM_COVER' AND r.object_key IN
            <foreach collection="keys" item="key" open="(" separator="," close=")">#{key}</foreach>
            </script>
            """)
    List<RoomCoverImage> listCovers(@Param("keys") List<String> keys);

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
