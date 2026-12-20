package com.voice.config.dao;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.config.dataobject.CountryDO;
import com.voice.config.model.CountryPageQuery;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 国家/地区。表在用户库 country。
 *
 * @author scx
 */
@Mapper
public interface CountryMapper {
    /** 普通读取与写入前的锁定读取共用完整字段。 */
    String DETAIL = """
            SELECT id, name, alpha2, alpha3, numeric_code, dial_code, flag_key, enabled, sort, created, modified
            FROM country
            WHERE id = #{id}
            """;

    /**
     * 按条件分页。排序只看 sort，相同序号再按主键。总数和翻页由 MyBatis-Plus 分页插件处理。
     *
     * @param page  页码和每页条数
     * @param query 筛选条件
     * @return 当前页，含总条数
     */
    @Select("""
            <script>
            SELECT id, name, alpha2, alpha3, numeric_code, dial_code, flag_key, enabled, sort, created, modified
            FROM country
            """ + CountrySql.FILTER + """
            ORDER BY sort ASC, id ASC
            </script>
            """)
    Page<CountryDO> page(Page<CountryDO> page, @Param("query") CountryPageQuery query);

    /**
     * 按主键读取。
     *
     * @param id 主键
     * @return 国家，不存在时为空
     */
    @Select(DETAIL)
    CountryDO getById(long id);

    /** 按配置主键取得最新值，锁保持到修改与审计快照生成结束。 */
    @Select(DETAIL + " FOR UPDATE")
    CountryDO lockById(long id);

    /**
     * 读出全部启用的国家，按排序从小到大。
     *
     * @return 启用国家
     */
    @Select("""
            SELECT id, name, alpha2, alpha3, numeric_code, dial_code, flag_key, sort
            FROM country
            WHERE enabled = 1
            ORDER BY sort ASC, id ASC
            """)
    List<CountryDO> listEnabled();

    /**
     * 新增一个国家，并回填主键。
     *
     * @param row 国家
     * @return 写入行数
     */
    @Insert("""
            INSERT INTO country (name, alpha2, alpha3, numeric_code, dial_code, flag_key, enabled, sort)
            VALUES (#{name}, #{alpha2}, #{alpha3}, #{numericCode}, #{dialCode}, #{flagKey}, #{enabled}, #{sort})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(CountryDO row);

    /**
     * 修改国家。不提供物理删除，停用用 enabled。
     *
     * @param row 主键和要写入的字段
     * @return 更新行数
     */
    @Update("""
            UPDATE country
            SET name = #{name},
                alpha2 = #{alpha2},
                alpha3 = #{alpha3},
                numeric_code = #{numericCode},
                dial_code = #{dialCode},
                flag_key = #{flagKey},
                enabled = #{enabled},
                sort = #{sort}
            WHERE id = #{id}
            """)
    int update(CountryDO row);
}
