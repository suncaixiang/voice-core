package com.voice.config.service;

import com.voice.common.api.OffsetPage;
import com.voice.config.dataobject.SensitiveWordDO;
import com.voice.config.model.SensitiveWordQuery;
import com.voice.config.model.command.SensitiveWordCommand;

/**
 * 屏蔽词规则。匹配时阿语和英语一起查。管理接口给后台维护词库。
 *
 * @author scx
 */
public interface SensitiveWordService {
    /**
     * 把文本中的屏蔽词换成 **。
     *
     * @param text 原文
     * @return 替换后的文本。原文为空时原样返回
     */
    String mask(String text);

    /**
     * 分页查询屏蔽词。
     *
     * @param query 词、类型和页码
     * @return 当前页
     */
    OffsetPage<SensitiveWordDO> page(SensitiveWordQuery query);

    /**
     * 按主键读取。不存在时抛出业务异常。
     *
     * @param id 主键
     * @return 屏蔽词
     */
    SensitiveWordDO get(long id);

    /**
     * 新增一条屏蔽词。同类型下已有相同词时拒绝。
     *
     * @param command 类型和词
     * @return 新主键
     */
    long create(SensitiveWordCommand command);

    /**
     * 修改类型和词。同类型下与其他行重复时拒绝。
     *
     * @param id 主键
     * @param command 类型和词
     */
    void update(long id, SensitiveWordCommand command);

    /**
     * 按主键删除。
     *
     * @param id 主键
     */
    void delete(long id);
}
