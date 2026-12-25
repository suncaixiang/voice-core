package com.voice.user.im.dao;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.im.dataobject.UserImAccountDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 声网 IM 账号。
 *
 * @author scx
 */
@Mapper
public interface UserImAccountMapper extends BaseMapper<UserImAccountDO> {
    /** 与正式账号注销一起提交，远端尚未注册或本地记录缺失也要确保能重试删除。 */
    @org.apache.ibatis.annotations.Insert("""
            INSERT INTO user_im_account(user_id, im_user_id, register_status)
            VALUES (#{userId}, #{username}, 'DELETE_PENDING')
            ON DUPLICATE KEY UPDATE register_status = 'DELETE_PENDING'
            """)
    void scheduleDeletion(@Param("userId") String userId, @Param("username") String username);

    /**
     * 按 8 位用户号读取。
     */
    @Select("SELECT * FROM user_im_account WHERE user_id = #{userId} LIMIT 1")
    UserImAccountDO getByUserId(@Param("userId") String userId);

    /**
     * 待注册、失败或待删除的行，按主键往后扫。
     */
    @Select("""
            SELECT * FROM user_im_account
            WHERE register_status IN ('PENDING', 'FAILED', 'DELETE_PENDING')
              AND id > #{afterId}
            ORDER BY id
            LIMIT #{limit}
            """)
    List<UserImAccountDO> listUnregisteredAfter(@Param("afterId") long afterId, @Param("limit") int limit);

    /**
     * 远端注册成功后写 uuid。只改还没成功的行，避免并发互相覆盖。
     */
    @Transactional(transactionManager = "userTransactionManager", propagation = Propagation.REQUIRES_NEW)
    @Update("""
            UPDATE user_im_account
            SET register_status = 'REGISTERED',
                provider_uuid = #{uuid},
                registered_at = #{registeredAt}
            WHERE id = #{id}
              AND register_status IN ('PENDING', 'FAILED')
            """)
    int markRegistered(@Param("id") long id, @Param("uuid") String uuid, @Param("registeredAt") LocalDateTime registeredAt);

    /**
     * 最近一次注册失败。已成功的行不动。
     */
    @Transactional(transactionManager = "userTransactionManager", propagation = Propagation.REQUIRES_NEW)
    @Update("""
            UPDATE user_im_account
            SET register_status = 'FAILED'
            WHERE id = #{id}
              AND register_status IN ('PENDING', 'FAILED')
            """)
    int markFailed(@Param("id") long id);

    /** 只有待补偿记录才能标记游客跳过，避免覆盖已注册的结果。 */
    @Update("""
            UPDATE user_im_account
            SET register_status = 'SKIPPED_GUEST'
            WHERE id = #{id}
              AND register_status IN ('PENDING', 'FAILED')
            """)
    int markGuestSkipped(@Param("id") long id);
}
