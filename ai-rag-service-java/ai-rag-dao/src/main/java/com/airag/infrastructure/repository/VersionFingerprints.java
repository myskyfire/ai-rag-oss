package com.airag.infrastructure.repository;

import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONUtil;

/**
 * 版本指纹计算（v1.36）。
 *
 * <p>把"生成某一版时用的运行时配置"压成一个稳定指纹：配置一变（切分策略、
 * embedding 模型、解析模式等任一参数变化）指纹即变，用于区分
 * "正文相同但生成配置不同"的版本，解决调切分策略后的版本混乱问题。</p>
 */
public final class VersionFingerprints {

    private VersionFingerprints() {}

    /**
     * 运行时配置快照 → SHA256 指纹。空配置返回 null。
     */
    public static String configFingerprint(String configJson) {
        if (configJson == null || configJson.isBlank()) {
            return null;
        }
        return DigestUtil.sha256Hex(configJson);
    }

    /**
     * 从运行时配置里提取 embedding 模型 code；非合法 JSON 或字段缺失返回 null。
     */
    public static String embeddingModel(String configJson) {
        if (configJson == null || configJson.isBlank()) {
            return null;
        }
        try {
            return JSONUtil.parseObj(configJson).getStr("embeddingModel");
        } catch (Exception ignore) {
            return null;
        }
    }
}
