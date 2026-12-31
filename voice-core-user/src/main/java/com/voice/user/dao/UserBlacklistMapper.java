package com.voice.user.dao;

import com.voice.user.model.BlacklistMember;
import com.voice.user.model.RelationState;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;

/**
 * 个人拉黑的有向记录。权限查询包含没有关注关系的用户。
 *
 * @author scx
 */
@Mapper
public interface UserBlacklistMapper {
    /** 只记录发起人的一个方向。 */
    @Insert("INSERT INTO user_blacklist(user_id,target_user_id) VALUES(#{actor},#{peer})")
    int add(@Param("actor") String actor, @Param("peer") String peer);

    /** 不允许解除对方设置的记录。 */
    @Delete("DELETE FROM user_blacklist WHERE user_id=#{actor} AND target_user_id=#{peer}")
    int remove(@Param("actor") String actor, @Param("peer") String peer);

    /** 只判断发起方向，供房间准入和关系变动使用。 */
    @Select("SELECT EXISTS(SELECT 1 FROM user_blacklist WHERE user_id=#{actor} AND target_user_id=#{peer})")
    boolean contains(@Param("actor") String actor, @Param("peer") String peer);

    /** 双向直接互动采用同一快照。 */
    @Select("""
            SELECT EXISTS(SELECT 1 FROM user_blacklist
            WHERE (user_id=#{actor} AND target_user_id=#{peer}) OR (user_id=#{peer} AND target_user_id=#{actor}))
            """)
    boolean restricted(@Param("actor") String actor, @Param("peer") String peer);

    /** 从目标账号出发，陌生人也要返回本人的按钮状态。 */
    @Select("""
            SELECT EXISTS(SELECT 1 FROM user_follow WHERE follower_id=#{actor} AND following_id=a.user_id
                         AND relation_status='ACTIVE') AS is_following,
                   EXISTS(SELECT 1 FROM user_follow WHERE following_id=#{actor} AND follower_id=a.user_id
                         AND relation_status='ACTIVE') AS followed,
                   EXISTS(SELECT 1 FROM user_blacklist WHERE user_id=#{actor} AND target_user_id=a.user_id) AS blocked_by_me,
                   EXISTS(SELECT 1 FROM user_blacklist WHERE target_user_id=#{actor} AND user_id=a.user_id) AS blocked_by_peer
            FROM user_account a WHERE a.user_id=#{peer} AND a.status<>'CANCELLED'
            """)
    RelationState state(@Param("actor") String actor, @Param("peer") String peer);

    /** 一次读取当前页所有受限对象，互拉只保留一个用户号。 */
    @Select("""
            <script>
            SELECT target_user_id FROM user_blacklist WHERE user_id=#{viewer} AND target_user_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            UNION
            SELECT user_id FROM user_blacklist WHERE target_user_id=#{viewer} AND user_id IN
            <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
            </script>
            """)
    List<String> restrictedUsers(@Param("viewer") String viewer, @Param("ids") Collection<String> ids);

    /** 只取房主主动拉黑的用户，反向不影响进房。 */
    @Select("SELECT target_user_id FROM user_blacklist WHERE user_id=#{actor}")
    List<String> targets(@Param("actor") String actor);

    /** 本人名单主键倒序，公开头像仍由展示层选择。 */
    @Select("""
            <script>
            SELECT b.id,b.created,a.user_id,a.nickname,a.avatar_key FROM user_blacklist b
            INNER JOIN user_account a ON a.user_id=b.target_user_id AND a.status &lt;&gt; 'CANCELLED'
            WHERE b.user_id=#{actor} <if test="before != null">AND b.id &lt; #{before}</if>
            ORDER BY b.id DESC LIMIT #{limit}
            </script>
            """)
    List<BlacklistMember> page(@Param("actor") String actor, @Param("before") Long before, @Param("limit") int limit);

    /** 注销与 IM 开通需覆盖没有关注记录的两个方向。 */
    @Select("""
            SELECT target_user_id FROM user_blacklist WHERE user_id=#{userId}
            UNION SELECT user_id FROM user_blacklist WHERE target_user_id=#{userId}
            """)
    List<String> peers(@Param("userId") String userId);

    /** 只有注销才同时删除两个方向，不能触发普通的恢复关系逻辑。 */
    @Delete("DELETE FROM user_blacklist WHERE user_id=#{userId} OR target_user_id=#{userId}")
    void clear(@Param("userId") String userId);
}
