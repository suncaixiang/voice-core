package com.voice.room.dao;

import com.voice.room.model.RoomSetting;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 业务库全局房间设置。仅操作固定编号的配置行。
 *
 * @author scx
 */
@Mapper
public interface RoomSettingMapper {
    /** 普通读取与写入前的锁定读取共用完整字段。 */
    String DETAIL = """
            SELECT id, default_room_cover_key, admin_limit, default_seat_mode,
                   default_queue_mode, default_seat_count, created, modified
            FROM room_setting WHERE id = 1
            """;

    /** 一次读取全部默认值，避免建房时混用不同版本的配置。 */
    @Select(DETAIL)
    RoomSetting getSingleton();

    /** 按配置主键取得最新值，锁保持到修改与审计快照生成结束。 */
    @Select(DETAIL + " FOR UPDATE")
    RoomSetting lockSingleton();

    /** 单条更新保存配置，未指定上麦方式时保留原设置。 */
    @Update("""
            UPDATE room_setting SET default_room_cover_key = #{defaultRoomCoverKey},
                admin_limit = #{adminLimit}, default_seat_mode = #{defaultSeatMode},
                default_queue_mode = #{defaultQueueMode}, default_seat_count = #{defaultSeatCount}
            WHERE id = 1
            """)
    int update(RoomSetting setting);
}
