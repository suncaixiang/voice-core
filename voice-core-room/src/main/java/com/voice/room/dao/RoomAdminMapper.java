package com.voice.room.dao;

import com.voice.room.dataobject.RoomInfoDO;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 按房间号串行维护管理员关系。
 *
 * @author scx
 */
@Mapper
public interface RoomAdminMapper {
    /** 锁定对应房间，保护管理员名额。 */
    @Select("SELECT * FROM room_info WHERE room_no = #{roomNo} FOR UPDATE")
    RoomInfoDO lock(@Param("roomNo") String roomNo);

    /** 读取最新管理员用户号，避免事务快照过期。 */
    @Select("SELECT user_id FROM room_admin WHERE room_no = #{roomNo} FOR UPDATE")
    List<String> admins(@Param("roomNo") String roomNo);

    /** 记录管理员和任命人。 */
    @Insert("INSERT INTO room_admin (room_no, user_id, created_by) VALUES (#{roomNo}, #{user}, #{owner})")
    int add(@Param("roomNo") String roomNo, @Param("user") String user, @Param("owner") String owner);

    /** 取消指定用户的管理员身份。 */
    @Delete("DELETE FROM room_admin WHERE room_no = #{roomNo} AND user_id = #{user}")
    int remove(@Param("roomNo") String roomNo, @Param("user") String user);

    /** 解散时移除本房间所有授权。 */
    @Delete("DELETE FROM room_admin WHERE room_no = #{roomNo}")
    int clear(@Param("roomNo") String roomNo);
}
