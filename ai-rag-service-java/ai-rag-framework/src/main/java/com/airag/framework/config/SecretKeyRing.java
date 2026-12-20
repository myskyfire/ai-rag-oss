package com.airag.framework.config;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 统一密钥环：管理「keyId → 32 字节 AES 密钥」映射及当前 active keyId，支撑在线密钥轮换。
 *
 * <p>密钥环数据来自环境变量 {@code RAG_SECRET_KEYRING}（JSON，Java 与 Python 共用同一份）：
 * <pre>
 * {"active":"k2026q1","keys":{"k2026q1":"&lt;base64 32B&gt;","k2025q4":"&lt;base64 32B&gt;"}}
 * </pre>
 * 其中 material 的解析交给 {@link SecretKeyProvider}：local 后端直接当 Base64 密钥，
 * vault 后端当 KV v2 secret 路径。解析结果按 keyId 缓存。</p>
 *
 * <p>轮换语义：加密永远用 {@code active} 对应的密钥并把 keyId 写进信封；解密按信封里的
 * keyId 从环中取历史密钥。因此新增一把密钥并切换 active 后，新写入用新密钥、历史密文
 * 仍可用旧密钥解开，无需停机重写数据。</p>
 *
 * <p>若环境变量未配置（{@link #isEnabled()} 为 false），调用方应回退到各自的 legacy 单
 * 密钥逻辑，保持完全向后兼容。</p>
 *
 * @author WorkBuddy
 * @since 2026-12-17
 */
public class SecretKeyRing {

    /** 跨语言共享的密钥环环境变量名。 */
    public static final String RING_ENV = "RAG_SECRET_KEYRING";

    private final SecretKeyProvider provider;
    private final Map<String, String> materials = new LinkedHashMap<>();
    private final Map<String, byte[]> resolved = new ConcurrentHashMap<>();
    private final String activeKeyId;

    public SecretKeyRing(SecretKeyProvider provider, String keyringJson) {
        this.provider = provider;
        String active = null;
        if (keyringJson != null && !keyringJson.isBlank()) {
            try {
                JSONObject root = JSONUtil.parseObj(keyringJson);
                active = root.getStr("active");
                JSONObject keys = root.getJSONObject("keys");
                if (keys != null) {
                    for (String keyId : keys.keySet()) {
                        String material = keys.getStr(keyId);
                        if (keyId != null && material != null && !material.isBlank()) {
                            materials.put(keyId, material);
                        }
                    }
                }
            } catch (Exception e) {
                throw new IllegalStateException("Malformed " + RING_ENV + " JSON", e);
            }
        }
        this.activeKeyId = (active != null && !active.isBlank()) ? active : null;
    }

    /** 从环境变量构建密钥环；provider 由调用方注入（local 或 vault）。 */
    public static SecretKeyRing fromEnv(SecretKeyProvider provider) {
        return new SecretKeyRing(provider, System.getenv(RING_ENV));
    }

    /** 是否配置了可用的多密钥环。未配置时调用方应走 legacy 逻辑。 */
    public boolean isEnabled() {
        return !materials.isEmpty() && activeKeyId != null && materials.containsKey(activeKeyId);
    }

    /** 当前加密使用的 keyId。 */
    public String getActiveKeyId() {
        return activeKeyId;
    }

    /** 当前加密密钥（32 字节）。 */
    public byte[] getActiveKey() {
        if (!isEnabled()) {
            throw new IllegalStateException("Secret key ring is not enabled");
        }
        return getKey(activeKeyId);
    }

    /** 按 keyId 取密钥（32 字节）。历史密钥只要还在环中就能解开旧密文。 */
    public byte[] getKey(String keyId) {
        if (keyId == null || keyId.isBlank()) {
            throw new IllegalArgumentException("Empty keyId");
        }
        byte[] cached = resolved.get(keyId);
        if (cached != null) {
            return cached;
        }
        String material = materials.get(keyId);
        if (material == null) {
            throw new IllegalArgumentException("Unknown keyId=" + keyId
                    + " (not present in " + RING_ENV + ")");
        }
        byte[] key = provider.resolve(keyId, material);
        resolved.put(keyId, key);
        return key;
    }

    /** 用配置的 provider 解析一段 legacy material（等价于把该 material 当单密钥解析）。 */
    public byte[] resolveLegacy(String keyId, String material) {
        return provider.resolve(keyId, material);
    }

    /** 环中已配置的 keyId 集合（只读）。 */
    public Map<String, String> keyIds() {
        return Collections.unmodifiableMap(materials);
    }

    /** 供运维/测试清空解析缓存，配合 Vault provider 的轮换即时生效。 */
    public void invalidateCache() {
        resolved.clear();
    }
}
