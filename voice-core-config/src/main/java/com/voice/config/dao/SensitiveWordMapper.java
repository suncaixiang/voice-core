package com.voice.config.dao;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.config.dataobject.SensitiveWordDO;
import com.voice.config.model.SensitiveWordPageQuery;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 屏蔽词。表在用户库 sensitive_word。
 *
 * @author scx
 */
@Mapper
public interface SensitiveWordMapper {
    /** 普通读取与写入前的锁定读取共用完整字段。 */
    String DETAIL = """
            SELECT id, word_type, word, created, modified
            FROM sensitive_word
            WHERE id = #{id}
            """;

    /**
     * 读出全部屏蔽词。阿语和英语一起返回，匹配时不看 word_type。
     *
     * @return 屏蔽词
     */
    @Select("SELECT word FROM sensitive_word")
    List<String> listWords();

    /**
     * 按条件分页查询屏蔽词。总数和翻页由 MyBatis-Plus 分页插件处理。
     *
     * @param page  页码和每页条数
     * @param query 筛选条件
     * @return 当前页，含总条数
     */
    @Select("""
            <script>
            SELECT id, word_type, word, created, modified FROM sensitive_word
            """ + SensitiveWordSql.FILTER + """
            ORDER BY id DESC
            </script>
            """)
    Page<SensitiveWordDO> page(Page<SensitiveWordDO> page, @Param("query") SensitiveWordPageQuery query);

    /**
     * 按主键读取。
     *
     * @param id 主键
     * @return 屏蔽词，不存在时为空
     */
    @Select(DETAIL)
    SensitiveWordDO getById(long id);

    /** 按配置主键取得最新值，锁保持到修改与审计快照生成结束。 */
    @Select(DETAIL + " FOR UPDATE")
    SensitiveWordDO lockById(long id);

    /**
     * 同一类型下相同的词有多少条。excludeId 用于编辑时排除自己。
     *
     * @param probe 类型、词和要排除的主键
     * @return 条数
     */
    @Select("""
            SELECT COUNT(*) FROM sensitive_word
            WHERE word_type = #{wordType}
              AND word = #{word}
              AND id <> #{id}
            """)
    long countSame(SensitiveWordDO probe);

    /**
     * 新增一条屏蔽词，并回填主键。
     *
     * @param row 类型和词
     * @return 写入行数
     */
    @Insert("""
            INSERT INTO sensitive_word (word_type, word)
            VALUES (#{wordType}, #{word})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(SensitiveWordDO row);

    /**
     * 修改类型和词。
     *
     * @param row 主键、类型和词
     * @return 更新行数
     */
    @Update("""
            UPDATE sensitive_word
            SET word_type = #{wordType}, word = #{word}
            WHERE id = #{id}
            """)
    int update(SensitiveWordDO row);

    /**
     * 按主键删除。
     *
     * @param id 主键
     * @return 删除行数
     */
    @Delete("DELETE FROM sensitive_word WHERE id = #{id}")
    int deleteById(long id);
}
