package com.voice.config.mybatis;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MySQL 分页插件。分页查询把 Page 传给 Mapper，由插件查总数并追加 LIMIT。
 *
 * @author scx
 */
@Configuration
public class MysqlPaginationConfiguration {
    /**
     * 分页插件。APP 的自动配置会装上它，后台的两个库要在各自的会话工厂里引用这一份。
     */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
        return interceptor;
    }
}
