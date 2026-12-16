package com.airag.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.airag.infrastructure.entity.CallbackInboxEntity;
import com.airag.infrastructure.mapper.CallbackInboxMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.springframework.stereotype.Repository;

/**
 * 内部回调的持久化幂等收件箱。
 *
 * <p>nonce 仅用于 HTTP 请求防重放；本收件箱以调用方、回调类型、callbackId 和
 * 业务请求摘要为边界处理可重试的逻辑回调。相同绑定返回重复，任何绑定不一致
 * 返回冲突，避免错误地吞掉另一任务或另一结果的回调。</p>
 */
@Repository
public class CallbackInboxRepository {

    public static final String TASK_CALLBACK = "task";
    public static final String EVAL_CALLBACK = "eval";
    /** 任务阶段时间线上报（来自 Python Worker 的 ingest 管线） */
    public static final String TASK_STAGE_CALLBACK = "stage";

    private final CallbackInboxMapper callbackInboxMapper;

    public CallbackInboxRepository(CallbackInboxMapper callbackInboxMapper) {
        this.callbackInboxMapper = callbackInboxMapper;
    }

    public ClaimResult claim(String callerSysId, String callbackId, String callbackType,
                             String taskCode, String payloadDigest) {
        if (callbackInboxMapper.insertIfAbsent(callerSysId, callbackId, callbackType,
                taskCode, payloadDigest) == 1) {
            return ClaimResult.NEW;
        }
        CallbackInboxEntity existing = callbackInboxMapper.selectOne(
                new LambdaQueryWrapper<CallbackInboxEntity>()
                        .eq(CallbackInboxEntity::getCallerSysId, callerSysId)
                        .eq(CallbackInboxEntity::getCallbackType, callbackType)
                        .eq(CallbackInboxEntity::getCallbackId, callbackId)
                        .last("limit 1"));
        if (existing != null
                && callbackType.equals(existing.getCallbackType())
                && taskCode.equals(existing.getTaskCode())
                && MessageDigest.isEqual(payloadDigest.getBytes(StandardCharsets.US_ASCII),
                existing.getPayloadDigest().getBytes(StandardCharsets.US_ASCII))) {
            return ClaimResult.DUPLICATE;
        }
        return ClaimResult.CONFLICT;
    }

    /**
     * 统一构造请求摘要，防止 JSON 字段顺序或空白影响幂等判断。
     */
    public static String payloadDigest(String canonicalPayload) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(
                    canonicalPayload.getBytes(StandardCharsets.UTF_8))).toUpperCase();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    public enum ClaimResult {
        NEW,
        DUPLICATE,
        CONFLICT
    }
}
