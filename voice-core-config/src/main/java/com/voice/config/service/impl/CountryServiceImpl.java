package com.voice.config.service.impl;

import com.voice.config.model.ConfigChange;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.voice.common.api.OffsetPage;
import com.voice.common.api.PageQuery;
import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;
import com.voice.common.text.Texts;
import com.voice.config.cache.CountryCache;
import com.voice.config.dao.CountryMapper;
import com.voice.config.dataobject.CountryDO;
import com.voice.config.model.CountryItem;
import com.voice.config.model.CountryPageQuery;
import com.voice.config.model.CountryQuery;
import com.voice.config.model.command.CountryCommand;
import com.voice.config.service.CountryService;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 国家配置。停用即可，不提供物理删除。
 *
 * @author scx
 */
@Service
public class CountryServiceImpl implements CountryService {
    private static final int NAME_LIMIT = 64;
    private static final int KEY_LIMIT = 128;
    @Resource
    private CountryMapper countries;
    /** 启用国家。增改后清掉。 */
    @Resource
    private CountryCache cache;

    /**
     * 按名称、二位代码、区号和启用状态分页。
     */
    @Override
    public OffsetPage<CountryDO> page(CountryQuery query) {
        int pageNo = PageQuery.page(query.getPage());
        int pageSize = PageQuery.size(query.getSize());
        Page<CountryDO> result = countries.page(new Page<>(pageNo, pageSize), condition(query));
        return new OffsetPage<>(result.getRecords(), result.getTotal(), pageNo, pageSize);
    }

    /**
     * 读取一条。没有这条记录时拒绝。
     */
    @Override
    public CountryDO get(long id) {
        return require(id);
    }

    /**
     * 写入一个国家，并清掉启用列表缓存。
     */
    @Override
    public long create(CountryCommand command) {
        CountryDO row = normalize(command, true);
        try {
            countries.insert(row);
        } catch (DuplicateKeyException ex) {
            // 二位、三位、数字代码各自唯一，撞键要告诉运营是哪一个重复。
            throw conflict(ex);
        }
        cache.clear();
        return row.getId();
    }

    /**
     * 修改一个国家，并清掉启用列表缓存。
     */
    @Override
    @org.springframework.transaction.annotation.Transactional(transactionManager = "userTransactionManager")
    public ConfigChange<CountryCommand> update(long id, CountryCommand command) {
        CountryDO current = countries.lockById(id);
        if (current == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "国家不存在");
        }
        CountryDO row = normalize(command, false);
        row.setId(id);
        // 编辑没传旗帜时保留原图，新建则在校验里拒绝空图。
        if (row.getFlagKey() == null) {
            row.setFlagKey(current.getFlagKey());
        }
        try {
            countries.update(row);
        } catch (DuplicateKeyException ex) {
            // 改代码时仍可能撞上别人的唯一键，按哪一种代码重复来拒绝。
            throw conflict(ex);
        }
        cache.clear();
        return new ConfigChange<>(current.clone(CountryCommand.class), row.clone(CountryCommand.class));
    }

    /**
     * 启用国家。先读缓存。
     */
    @Override
    public List<CountryItem> enabled() {
        return cache.enabled();
    }

    /**
     * 二位代码必须在启用列表里。
     */
    @Override
    public boolean enabled(String alpha2) {
        // 空国家码不可能在启用列表里，不必扫缓存。
        if (alpha2 == null || alpha2.isBlank()) {
            return false;
        }
        String code = alpha2.strip().toUpperCase();
        // 只认启用列表里的二位代码，停用国家不能通过资料校验。
        for (CountryItem item : cache.enabled()) {
            if (code.equals(item.getAlpha2())) {
                return true;
            }
        }
        return false;
    }

    private CountryPageQuery condition(CountryQuery query) {
        CountryPageQuery condition = new CountryPageQuery();
        condition.setName(Texts.like(query.getName()));
        condition.setAlpha2(codeFilter(query.getAlpha2()));
        condition.setDialCode(dialFilter(query.getDialCode()));
        condition.setEnabled(enabledFilter(query.getEnabled()));
        return condition;
    }

    private static CountryDO normalize(CountryCommand command, boolean creating) {
        CountryDO row = new CountryDO();
        row.setName(requireName(command.getName()));
        row.setAlpha2(requireLetters(command.getAlpha2(), 2, "二位代码"));
        row.setAlpha3(requireLetters(command.getAlpha3(), 3, "三位代码"));
        row.setNumericCode(requireNumeric(command.getNumericCode()));
        row.setDialCode(requireDial(command.getDialCode()));
        row.setFlagKey(flag(command.getFlagKey(), creating));
        row.setEnabled(requireEnabled(command.getEnabled()));
        row.setSort(requireSort(command.getSort()));
        return row;
    }

    private CountryDO require(long id) {
        CountryDO row = countries.getById(id);
        // 主键不存在时更新会改 0 行，这里直接拒绝。
        if (row == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "国家不存在");
        }
        return row;
    }

    private static String requireName(String name) {
        // 名称给运营识别，空白无法在列表里辨认。
        if (name == null || name.isBlank()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "国家名称不能为空");
        }
        String text = name.strip();
        // 列长 64，超长不能静默截断。
        if (text.length() > NAME_LIMIT) {
            throw new BizException(ErrorCode.BAD_REQUEST, "国家名称最长 64 个字符");
        }
        return text;
    }

    private static String requireLetters(String value, int length, String label) {
        String text = value == null ? "" : value.strip().toUpperCase();
        // 二位和三位代码必须是固定长度的字母，数字和符号不是 ISO 代码。
        if (text.length() != length || !letters(text)) {
            throw new BizException(ErrorCode.BAD_REQUEST, label + "不正确");
        }
        return text;
    }

    private static boolean letters(String text) {
        // 进入这里之前已经转成大写，只接受 A 到 Z。
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 'A' || c > 'Z') {
                return false;
            }
        }
        return true;
    }

    private static String requireNumeric(String value) {
        String text = value == null ? "" : value.strip();
        // 数字代码固定 3 位，区号那种 1 到 4 位不能填到这里。
        if (text.length() != 3 || !digits(text)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "数字代码不正确");
        }
        return text;
    }

    private static String requireDial(String value) {
        String text = digitsOnly(value);
        // 去掉加号和空格后必须是 1 到 4 位数字，否则不是区号。
        if (text.length() < 1 || text.length() > 4) {
            throw new BizException(ErrorCode.BAD_REQUEST, "电话区号不正确");
        }
        return text;
    }

    private static String flag(String value, boolean creating) {
        // 新建必须有旗帜；编辑留空表示不改，由调用方保留原图。
        if (value == null || value.isBlank()) {
            if (creating) {
                throw new BizException(ErrorCode.BAD_REQUEST, "请上传旗帜");
            }
            return null;
        }
        String text = value.strip();
        // 对象键超长不是合法存储键。
        if (text.length() > KEY_LIMIT) {
            throw new BizException(ErrorCode.BAD_REQUEST, "旗帜不正确");
        }
        return text;
    }

    private static int requireEnabled(Integer enabled) {
        // 启用只有 0 和 1，缺省或第三态会让上下线对不上。
        if (enabled == null || (enabled != 0 && enabled != 1)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "启用状态不正确");
        }
        return enabled;
    }

    private static int requireSort(Integer sort) {
        // 列表靠排序决定先后，缺省无法和已有国家比较。
        if (sort == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "排序不能为空");
        }
        return sort;
    }

    private static Integer enabledFilter(Integer enabled) {
        // 不传状态含停用，不能默认成只查启用。
        if (enabled == null) {
            return null;
        }
        // 库里只有 0 和 1，其他值筛出来一定是空页。
        if (enabled != 0 && enabled != 1) {
            throw new BizException(ErrorCode.BAD_REQUEST, "启用状态不正确");
        }
        return enabled;
    }

    private static String codeFilter(String alpha2) {
        // 不传二位代码表示不按国家筛。
        if (alpha2 == null || alpha2.isBlank()) {
            return null;
        }
        // 库里存大写，查询不转会漏掉。
        return alpha2.strip().toUpperCase();
    }

    private static String dialFilter(String dialCode) {
        // 不传区号不筛选。
        if (dialCode == null || dialCode.isBlank()) {
            return null;
        }
        String text = digitsOnly(dialCode);
        // 去掉非数字后什么都不剩，说明不是区号，这一项不参与筛选。
        return text.isEmpty() ? null : text;
    }

    private static String digitsOnly(String value) {
        // 空入参没有数字可抽。
        if (value == null) {
            return "";
        }
        StringBuilder digits = new StringBuilder();
        // 加号、空格和横线不参与区号比较。
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '0' && c <= '9') {
                digits.append(c);
            }
        }
        return digits.toString();
    }

    private static boolean digits(String text) {
        // 数字代码不能夹字母，否则会和区号的宽松抽取混在一起。
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private static BizException conflict(DuplicateKeyException ex) {
        String message = ex.getMessage() == null ? "" : ex.getMessage();
        // 唯一索引名对应哪一种代码，方便运营改对应字段。
        if (message.contains("uk_alpha2")) {
            return new BizException(ErrorCode.CONFLICT, "二位代码已存在");
        }
        if (message.contains("uk_alpha3")) {
            return new BizException(ErrorCode.CONFLICT, "三位代码已存在");
        }
        if (message.contains("uk_numeric_code")) {
            return new BizException(ErrorCode.CONFLICT, "数字代码已存在");
        }
        // 其他唯一约束仍按代码冲突返回，不把数据库原文抛出去。
        return new BizException(ErrorCode.CONFLICT, "国家代码已存在");
    }
}
