package com.voice.room.dao;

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
    /** 通过用户号反查管理的房间，按房间号固定撤权次序。 */
    @Select("SELECT room_no FROM room_admin WHERE user_id = #{userId} ORDER BY room_no")
    List<String> roomsOf(@Param("userId") String userId);

    /** 公开详情只判断查看者是否有编辑封面的权限，无需锁定管理员记录。 */
    @Select("SELECT EXISTS(SELECT 1 FROM room_admin WHERE room_no=#{roomNo} AND user_id=#{userId})")
    boolean canEdit(@Param("roomNo") String roomNo, @Param("userId") String userId);

    /** 按唯一键做当前读，权限复核只锁定操作人的管理员记录。 */
    @Select("SELECT EXISTS(SELECT 1 FROM room_admin WHERE room_no=#{roomNo} AND user_id=#{userId} FOR UPDATE)")
    boolean isAdmin(@Param("roomNo") String roomNo, @Param("userId") String userId);

    /** 调用方已持有房间行锁，新增管理员时只统计当前房间名额。 */
    @Select("SELECT COUNT(*) FROM room_admin WHERE room_no=#{roomNo} FOR UPDATE")
    int countAdmins(@Param("roomNo") String roomNo);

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
