package com.voice.config.model;

/**
 * 配置写事务内的实际变更，供运营端按字段生成审计摘要。
 *
 * @param before 锁定时的原值
 * @param after 本次写入的规范化值
 * @param <T> 对应的业务配置
 * @author scx
 */
public record ConfigChange<T>(T before, T after) {
}
