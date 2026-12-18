package com.voice.user.util;

import com.voice.common.error.BizException;
import com.voice.common.error.ErrorCode;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/**
 * 出生日期是 yyyy-MM-dd 字符串。是否满 18 岁按 UTC+3 的当天计算。
 *
 * @author scx
 */
public final class Ages {
    private Ages() {
    }

    public static LocalDate parse(String birthDate) {
        // 空值和明显不是日期的文本直接拒绝，避免解析异常和格式错误混在一起。
        if (birthDate == null || !birthDate.matches("\\d{4}-\\d{2}-\\d{2}")) {
            throw new BizException(ErrorCode.BAD_REQUEST, "出生日期格式应为yyyy-MM-dd");
        }
        try {
            return LocalDate.parse(birthDate);
        } catch (DateTimeParseException ex) {
            // 2024-02-31 能过正则，但日历上不存在，仍按格式错误返回。
            throw new BizException(ErrorCode.BAD_REQUEST, "出生日期格式应为yyyy-MM-dd");
        }
    }

    /** 公开名单只展示周岁。游客缺生日或历史日期无效时留空，不能影响整页。 */
    public static Integer years(String birthDate, LocalDate today) {
        if (birthDate == null || birthDate.isBlank()) {
            return null;
        }
        try {
            LocalDate birth = LocalDate.parse(birthDate);
            if (birth.isAfter(today)) {
                return null;
            }
            // 与成年判断一样，闰日生日在平年按 2 月末计算。
            int years = today.getYear() - birth.getYear();
            return birth.plusYears(years).isAfter(today) ? years - 1 : years;
        } catch (DateTimeParseException ex) {
            // 读取历史资料时忽略异常日期，写入校验仍沿用 parse。
            return null;
        }
    }

    public static boolean adult(String birthDate, LocalDate today) {
        LocalDate birth = parse(birthDate);
        // 未来日期不能当生日，满 18 岁的比较也没有意义。
        if (birth.isAfter(today)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "出生日期不能晚于今天");
        }
        return !birth.plusYears(18).isAfter(today);
    }
}
