package com.voice.user.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.voice.user.dataobject.BizOutboxDO;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 业务出站帧。
 *
 * @author scx
 */
@Mapper
public interface BizOutboxMapper extends BaseMapper<BizOutboxDO> {
    /** 按接收人和帧类型找最早未确认回执，补发不依赖 Redis 曾经是否有订阅者。 */
    @Select("""
            SELECT id, payload FROM biz_outbox
            WHERE user_id = #{userId} AND message_type = #{type}
              AND status IN ('PENDING', 'PROCESSING', 'FAILED', 'SENT')
            ORDER BY id LIMIT 1
            """)
    BizOutboxDO firstUnconfirmed(@Param("userId") String userId, @Param("type") String type);

    /** 确认可能早于发布线程回写 SENT，清除领取令牌防止迟到结果覆盖确认状态。 */
    @Update("""
            UPDATE biz_outbox SET status = 'ACKED', claim_token = NULL, locked_until = NULL,
                next_retry_time = NULL, last_error = NULL
            WHERE id = #{id} AND user_id = #{userId} AND message_type = #{type} AND status != 'ACKED'
            """)
    int acknowledge(@Param("userId") String userId, @Param("type") String type, @Param("id") long id);

    /**
     * 同事务写入待发布帧。
     *
     * @param row 接收人、type、载荷和时间
     * @return 写入行数
     */
    @Insert("""
            INSERT INTO biz_outbox (user_id, message_type, payload, status, created)
            VALUES (#{userId}, #{messageType}, #{payload}, #{status}, #{created})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertPending(BizOutboxDO row);

    /**
     * 取出待发布行，按写入先后。
     *
     * @param limit 本批条数
     * @return 待发布行
     */
    @Select("""
            SELECT id, user_id, message_type, payload, status, created, published_at
            FROM biz_outbox
            WHERE (status = 'PENDING' AND (next_retry_time IS NULL OR next_retry_time <= #{now}))
               OR (status = 'PROCESSING' AND locked_until <= #{now})
            ORDER BY id
            LIMIT #{limit}
            """)
    List<BizOutboxDO> listPending(@Param("limit") int limit, @Param("now") LocalDateTime now);

    /** 即时发送和补偿共用领取条件。领取事务在网络调用前结束。 */
    @Transactional(transactionManager = "userTransactionManager", propagation = Propagation.REQUIRES_NEW)
    @Update("""
            <script>
            UPDATE biz_outbox SET status='PROCESSING', claim_token=#{token}, locked_until=#{until}
            WHERE id IN <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
              AND ((status='PENDING' AND (next_retry_time IS NULL OR next_retry_time &lt;= #{now}))
                OR (status='PROCESSING' AND locked_until &lt;= #{now}))
            </script>
            """)
    int claim(@Param("ids") List<Long> ids, @Param("token") String token, @Param("now") LocalDateTime now,
            @Param("until") LocalDateTime until);

    /** 部分记录已由其他实例领取时，只确认本轮成功取得的主键。 */
    @Select("""
            <script>
            SELECT id FROM biz_outbox
            WHERE id IN <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
              AND status='PROCESSING' AND claim_token=#{token}
            </script>
            """)
    List<Long> owned(@Param("ids") List<Long> ids, @Param("token") String token);

    /** 领取编号防止旧任务覆盖已被重新领取的结果。 */
    @Transactional(transactionManager = "userTransactionManager", propagation = Propagation.REQUIRES_NEW)
    @Update("""
            <script>
            UPDATE biz_outbox SET status='SENT', published_at=#{now}, locked_until=NULL,
                claim_token=NULL, next_retry_time=NULL, last_error=NULL
            WHERE id IN <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
              AND claim_token=#{token} AND status='PROCESSING'
            </script>
            """)
    int markSent(@Param("ids") List<Long> ids, @Param("token") String token, @Param("now") LocalDateTime now);

    /** 失败后按次数退避，错误仅记录类型，不记录载荷或凭证。 */
    @Transactional(transactionManager = "userTransactionManager", propagation = Propagation.REQUIRES_NEW)
    @Update("""
            UPDATE biz_outbox SET status=IF(retry_count+1 >= #{max}, 'FAILED', 'PENDING'),
                next_retry_time=TIMESTAMPADD(SECOND, LEAST(900,15 * POW(2,LEAST(retry_count,6))), #{now}),
                retry_count=retry_count+1, last_error=#{error}, claim_token=NULL, locked_until=NULL
            WHERE id=#{id} AND claim_token=#{token} AND status='PROCESSING'
            """)
    int retry(@Param("id") long id, @Param("token") String token, @Param("now") LocalDateTime now,
            @Param("max") int max, @Param("error") String error);
}
