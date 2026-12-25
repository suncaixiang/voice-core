package com.voice.config.service.impl;

import com.voice.config.model.ConfigChange;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.common.api.OffsetPage;
import com.voice.common.api.PageQuery;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.Texts;
import com.voice.config.cache.SensitiveWordCache;
import com.voice.config.dao.SensitiveWordMapper;
import com.voice.config.dataobject.SensitiveWordDO;
import com.voice.config.enums.SensitiveWordType;
import com.voice.config.model.SensitiveWordPageQuery;
import com.voice.config.model.SensitiveWordQuery;
import com.voice.config.model.command.SensitiveWordCommand;
import com.voice.config.service.SensitiveWordService;
import com.voice.config.util.SensitiveText;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 屏蔽词规则。匹配时阿语和英语一起查。管理接口给后台维护词库。
 *
 * @author scx
 */
@Service
public class SensitiveWordServiceImpl implements SensitiveWordService {
    private static final int WORD_LIMIT = 128;
    @Resource
    private SensitiveWordMapper words;
    /** 匹配用的词库。增删改后清掉。 */
    @Resource
    private SensitiveWordCache cache;

    /** 返回清洗后的全量词库，空数组表示客户端也应清空本地词库。 */
    @Override
    public java.util.List<String> listWords() {
        return cache.words();
    }

    /**
     * 替换屏蔽词。词从缓存取，没有缓存时再读库。
     *
     * @param text 原文
     * @return 替换后的文本
     */
    @Override
    public String mask(String text) {
        // 空文本没有词可替换，原样返回，也不必读缓存。
        if (text == null || text.isEmpty()) {
            return text;
        }
        return masker().apply(text);
    }

    /** 在调用时取得词表，避免逐字段读取 Redis。 */
    @Override
    public java.util.function.UnaryOperator<String> masker() {
        var snapshot = cache.words();
        return text -> SensitiveText.mask(text, snapshot);
    }

    /**
     * 按词和类型分页。类型不合法时拒绝，空类型表示全部。
     */
    @Override
    public OffsetPage<SensitiveWordDO> page(SensitiveWordQuery query) {
        int pageNo = PageQuery.page(query.getPage());
        int pageSize = PageQuery.size(query.getSize());
        SensitiveWordPageQuery condition = new SensitiveWordPageQuery();
        condition.setWord(Texts.like(query.getWord()));
        condition.setWordType(filterType(query.getWordType()));
        Page<SensitiveWordDO> result = words.page(new Page<>(pageNo, pageSize), condition);
        return new OffsetPage<>(result.getRecords(), result.getTotal(), pageNo, pageSize);
    }

    /**
     * 读取一条。没有这条记录时拒绝。
     */
    @Override
    public SensitiveWordDO get(long id) {
        return require(id);
    }

    /**
     * 写入一条，并清掉匹配缓存。
     */
    @Override
    @org.springframework.transaction.annotation.Transactional(transactionManager = "userTransactionManager")
    public long create(SensitiveWordCommand command) {
        SensitiveWordDO row = normalize(command);
        row.setId(0L);
        ensureUnique(row);
        try {
            words.insert(row);
        } catch (DuplicateKeyException ex) {
            // 插入前查过仍可能并发插入同一词，唯一键兜住。
            throw new BizException(ErrorCode.CONFLICT, "屏蔽词已存在");
        }
        cache.clear();
        return row.getId();
    }

    /**
     * 修改一条，并清掉匹配缓存。
     */
    @Override
    @org.springframework.transaction.annotation.Transactional(transactionManager = "userTransactionManager")
    public ConfigChange<SensitiveWordCommand> update(long id, SensitiveWordCommand command) {
        SensitiveWordDO current = words.lockById(id);
        if (current == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "屏蔽词不存在");
        }
        SensitiveWordDO row = normalize(command);
        row.setId(id);
        ensureUnique(row);
        try {
            // 并发删除后更新碰不到行，不能清缓存后假装改成功。
            if (words.update(row) == 0) {
                throw new BizException(ErrorCode.NOT_FOUND, "屏蔽词不存在");
            }
        } catch (DuplicateKeyException ex) {
            // 改词时仍可能撞上另一条已有的词。
            throw new BizException(ErrorCode.CONFLICT, "屏蔽词已存在");
        }
        cache.clear();
        return new ConfigChange<>(current.clone(SensitiveWordCommand.class), row.clone(SensitiveWordCommand.class));
    }

    /**
     * 删除一条，并清掉匹配缓存。
     */
    @Override
    @org.springframework.transaction.annotation.Transactional(transactionManager = "userTransactionManager")
    public SensitiveWordCommand delete(long id) {
        SensitiveWordDO current = words.lockById(id);
        if (current == null || words.deleteById(id) == 0) {
            throw new BizException(ErrorCode.NOT_FOUND, "屏蔽词不存在");
        }
        cache.clear();
        return current.clone(SensitiveWordCommand.class);
    }

    private SensitiveWordDO require(long id) {
        SensitiveWordDO row = words.getById(id);
        // 改和删都要先确认这条还在，避免对空主键清缓存。
        if (row == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "屏蔽词不存在");
        }
        return row;
    }

    private void ensureUnique(SensitiveWordDO row) {
        // 同一类型下词不能重复。写入前拒绝，避免等唯一索引才报错。
        if (words.countSame(row) > 0) {
            throw new BizException(ErrorCode.CONFLICT, "屏蔽词已存在");
        }
    }

    private static SensitiveWordDO normalize(SensitiveWordCommand command) {
        SensitiveWordDO row = new SensitiveWordDO();
        row.setWordType(requireType(command.getWordType()));
        row.setWord(requireWord(command.getWord()));
        return row;
    }

    /**
     * 查询条件里的类型。空表示不筛选，有值时必须是 ARABIC 或 ENGLISH。
     */
    private static String filterType(String wordType) {
        // 查询不传类型表示阿语和英语一起看。
        if (wordType == null || wordType.isBlank()) {
            return null;
        }
        return requireType(wordType);
    }

    private static String requireType(String wordType) {
        // 写入必须指定类型，否则匹配时不知道进哪一套。
        if (wordType == null || wordType.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "屏蔽词类型不正确");
        }
        String type = wordType.strip();
        try {
            SensitiveWordType.valueOf(type);
        } catch (IllegalArgumentException ex) {
            // 枚举外的类型写进去后匹配端不会加载。
            throw new BizException(ErrorCode.BAD_REQUEST, "屏蔽词类型不正确");
        }
        return type;
    }

    private static String requireWord(String word) {
        // 空词会在任意位置命中，不能入库。
        if (word == null || word.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "屏蔽词不能为空");
        }
        String text = word.strip();
        // 超过 128 个字符不能静默截断，否则匹配和后台看到的词不一致。
        if (text.length() > WORD_LIMIT) {
            throw new BizException(ErrorCode.BAD_REQUEST, "屏蔽词最长 128 个字符");
        }
        return text;
    }

}
