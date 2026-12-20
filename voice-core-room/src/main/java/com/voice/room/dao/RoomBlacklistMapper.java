package com.voice.room.dao;

import com.voice.room.dataobject.RoomBlacklistDO;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;

/**
 * 房间黑名单关系。
 *
 * @author scx
 */
@Mapper
public interface RoomBlacklistMapper {
    /** 按房间和账号检查有效关系。 */
    @Select("SELECT EXISTS(SELECT 1 FROM room_blacklist WHERE room_no=#{room} AND user_id=#{user})")
    boolean contains(@Param("room") String room, @Param("user") String user);

    /** 仅在房间黑名单缓存缺失时加载，调用方已锁定房间。 */
    @Select("SELECT user_id FROM room_blacklist WHERE room_no=#{room} FOR UPDATE")
    List<String> users(String room);

    /** 同一房间的关系变更均持有主表行锁。 */
    @Insert("INSERT INTO room_blacklist(room_no,user_id,operator_user_id) VALUES(#{room},#{user},#{actor})")
    void add(@Param("room") String room, @Param("user") String user, @Param("actor") String actor);

    /** 只解除指定用户的关系。 */
    @Delete("DELETE FROM room_blacklist WHERE room_no=#{room} AND user_id=#{user}")
    int remove(@Param("room") String room, @Param("user") String user);

    /** 解散时回收该房间的有效关系。 */
    @Delete("DELETE FROM room_blacklist WHERE room_no=#{room}")
    void clear(String room);

    /** 按加入顺序倒序翻页，操作人的资料不参与查询。 */
    @Select("<script>SELECT id,room_no,user_id,operator_user_id,created,modified FROM room_blacklist "
            + "WHERE room_no=#{room} <if test='cursor != null'>AND id &lt; #{cursor}</if> ORDER BY id DESC LIMIT #{size}</script>")
    List<RoomBlacklistDO> page(@Param("room") String room, @Param("cursor") Long cursor, @Param("size") int size);
}
