package com.airag.framework.config;

/**
 * 密钥材料解析策略。
 *
 * <p>密钥环里每个 keyId 记录一段 material，由本接口把 material 解析成 32 字节 AES 密钥。
 * 不同 KMS 后端实现不同策略：本地后端直接把 material 当 base64 密钥；Vault 后端把
 * material 当 KV v2 路径，运行时通过 HTTP 拉取真实密钥。</p>
 *
 * @author WorkBuddy
 * @since 2026-12-17
 */
public interface SecretKeyProvider {

    /** 后端标识，用于启动日志与审计。 */
    String type();

    /**
     * 解析密钥材料。
     *
     * @param keyId    密钥版本号（如 k2025q4），用于错误信息与 Vault 路径兜底
     * @param material 密钥环中记录的材料（base64 密钥 / Vault 路径）
     * @return 32 字节 AES 密钥
     */
    byte[] resolve(String keyId, String material);
}
