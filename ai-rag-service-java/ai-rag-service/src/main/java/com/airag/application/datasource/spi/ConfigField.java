package com.airag.application.datasource.spi;

import java.util.List;

/**
 * 连接器配置字段声明：一份 schema 同时驱动前端动态表单与后端校验。
 *
 * <p>用 record 表达，Jackson 可直接序列化给管理端下拉/表单接口消费。</p>
 *
 * @param key      配置键，对应 config_json 里的字段名
 * @param label    前端展示名
 * @param type     字段类型：text / secret / url / select / number / boolean
 * @param required 是否必填
 * @param options  type=select 时的候选项，其他类型可为空列表
 * @param help     字段说明（每个输入框都要说得出来意义）
 * @author Copilot
 * @since 2026-12-18
 */
public record ConfigField(
        String key,
        String label,
        String type,
        boolean required,
        List<String> options,
        String help) {

    public static ConfigField text(String key, String label, boolean required, String help) {
        return new ConfigField(key, label, "text", required, List.of(), help);
    }

    public static ConfigField secret(String key, String label, boolean required, String help) {
        return new ConfigField(key, label, "secret", required, List.of(), help);
    }

    public static ConfigField url(String key, String label, boolean required, String help) {
        return new ConfigField(key, label, "url", required, List.of(), help);
    }

    public static ConfigField select(String key, String label, boolean required, List<String> options, String help) {
        return new ConfigField(key, label, "select", required, options == null ? List.of() : options, help);
    }

    public static ConfigField bool(String key, String label, boolean required, String help) {
        return new ConfigField(key, label, "boolean", required, List.of(), help);
    }

    public static ConfigField number(String key, String label, boolean required, String help) {
        return new ConfigField(key, label, "number", required, List.of(), help);
    }
}
