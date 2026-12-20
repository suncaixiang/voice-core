package com.voice.config.dao;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.config.dataobject.BannerDO;
import com.voice.config.model.BannerPageQuery;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * Banner。表在用户库 banner。
 *
 * @author scx
 */
@Mapper
public interface BannerMapper {
    /** 普通读取与写入前的锁定读取共用完整字段。 */
    String DETAIL = """
            SELECT id, placement, title, image_key, jump_type, page_code, jump_target, enabled, sort,
                   start_at, end_at, created, modified
            FROM banner
            WHERE id = #{id}
            """;

    /**
     * 按位置和启用状态分页。排序只看 sort，相同序号再按主键。总数和翻页由分页插件处理。
     *
     * @param page  页码和每页条数
     * @param query 筛选条件
     * @return 当前页，含总条数
     */
    @Select("""
            <script>
            SELECT id, placement, title, image_key, jump_type, page_code, jump_target, enabled, sort,
                   start_at, end_at, created, modified
            FROM banner
            """ + BannerSql.FILTER + """
            ORDER BY sort ASC, id ASC
            </script>
            """)
    Page<BannerDO> page(Page<BannerDO> page, @Param("query") BannerPageQuery query);

    /**
     * 按主键读取。
     *
     * @param id 主键
     * @return Banner，不存在时为空
     */
    @Select(DETAIL)
    BannerDO getById(long id);

    /** 按配置主键取得最新值，锁保持到修改与审计快照生成结束。 */
    @Select(DETAIL + " FOR UPDATE")
    BannerDO lockById(long id);

    /**
     * 读出某个位置全部启用的 Banner。时间是否生效由读取方再判断。
     *
     * @param placement HOME 或 DISCOVER
     * @return 按 sort、主键从小到大
     */
    @Select("""
            SELECT id, image_key, jump_type, page_code, jump_target, sort, start_at, end_at
            FROM banner
            WHERE placement = #{placement}
              AND enabled = 1
            ORDER BY sort ASC, id ASC
            """)
    List<BannerDO> listEnabled(String placement);

    /**
     * 新增一条 Banner，并回填主键。
     *
     * @param row Banner
     * @return 写入行数
     */
    @Insert("""
            INSERT INTO banner (placement, title, image_key, jump_type, page_code, jump_target, enabled, sort, start_at, end_at)
            VALUES (#{placement}, #{title}, #{imageKey}, #{jumpType}, #{pageCode}, #{jumpTarget}, #{enabled}, #{sort},
                    #{startAt}, #{endAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(BannerDO row);

    /**
     * 修改 Banner。不提供物理删除，停用用 enabled。
     *
     * @param row 主键和要写入的字段
     * @return 更新行数
     */
    @Update("""
            UPDATE banner
            SET placement = #{placement},
                title = #{title},
                image_key = #{imageKey},
                jump_type = #{jumpType},
                page_code = #{pageCode},
                jump_target = #{jumpTarget},
                enabled = #{enabled},
                sort = #{sort},
                start_at = #{startAt},
                end_at = #{endAt}
            WHERE id = #{id}
            """)
    int update(BannerDO row);
}
