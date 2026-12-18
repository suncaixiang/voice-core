package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.dataobject.UserFollowRecordDO;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;

/**
 * 关注、取关流水。
 *
 * @author scx
 */
@Mapper
public interface UserFollowRecordMapper extends BaseMapper<UserFollowRecordDO> {
    /**
     * 写入一条关注或取关流水。
     *
     * @param row 双方、动作和时间
     * @return 写入行数
     */
    @Insert("""
            INSERT INTO user_follow_record
              (follower_id, following_id, record_type, created)
            VALUES
              (#{followerId}, #{followingId}, #{recordType}, #{created})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertRecord(UserFollowRecordDO row);
}
