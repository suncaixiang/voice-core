package com.voice.room.dao;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.room.dataobject.RoomBackgroundDO;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 房间背景图库。
 *
 * @author scx
 */
@Mapper
public interface RoomBackgroundMapper {
    /**
     * 按启用状态分页。排序只看 sort，相同再按主键。
     *
     * @param page    页码和每页条数
     * @param enabled 1 启用，0 停用。空表示不限
     * @return 当前页
     */
    @Select("""
            <script>
            SELECT id, name, object_key, enabled, sort, created, modified
            FROM room_background
            <if test="enabled != null">
              WHERE enabled = #{enabled}
            </if>
            ORDER BY sort ASC, id ASC
            </script>
            """)
    Page<RoomBackgroundDO> page(Page<RoomBackgroundDO> page, @Param("enabled") Integer enabled);

    /**
     * 按主键读取。
     *
     * @param id 主键
     * @return 图库行，没有时为空
     */
    @Select("""
            SELECT id, name, object_key, enabled, sort, created, modified
            FROM room_background
            WHERE id = #{id}
            """)
    RoomBackgroundDO getById(long id);

    /**
     * 启用中的背景。按 sort、主键从小到大。
     *
     * @return 图库
     */
    @Select("""
            SELECT id, name, object_key, enabled, sort, created, modified
            FROM room_background
            WHERE enabled = 1
            ORDER BY sort ASC, id ASC
            """)
    List<RoomBackgroundDO> listEnabled();

    /**
     * 启用中的这一张。
     *
     * @param objectKey 对象键
     * @return 图库行，没有或停用时为空
     */
    @Select("""
            SELECT id, name, object_key, enabled, sort, created, modified
            FROM room_background
            WHERE object_key = #{objectKey}
              AND enabled = 1
            LIMIT 1
            """)
    RoomBackgroundDO getEnabledByObjectKey(@Param("objectKey") String objectKey);

    /**
     * 新增一条，并回填主键。
     *
     * @param row 图库
     * @return 写入行数
     */
    @Insert("""
            INSERT INTO room_background (name, object_key, enabled, sort)
            VALUES (#{name}, #{objectKey}, #{enabled}, #{sort})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(RoomBackgroundDO row);

    /**
     * 修改图库。不提供物理删除。
     *
     * @param row 主键和要写入的字段
     * @return 更新行数
     */
    @Update("""
            UPDATE room_background
            SET name = #{name},
                object_key = #{objectKey},
                enabled = #{enabled},
                sort = #{sort}
            WHERE id = #{id}
            """)
    int update(RoomBackgroundDO row);
}
