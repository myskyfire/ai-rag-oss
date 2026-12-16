package com.airag.controller;

import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.identity.service.OffboardingUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A6：离职回收内部端点（供 HR/SSO 离职事件回调）。
 *
 * <p>内网路径，触发账号停用 + API Key 撤销 + 团队退出。幂等，可安全重试。</p>
 */
@RestController
@RequestMapping("/internal/rag/users")
public class InternalOffboardingController {

    private static final Logger LOGGER = LoggerFactory.getLogger(InternalOffboardingController.class);

    private final OffboardingUseCase offboardingUseCase;

    public InternalOffboardingController(OffboardingUseCase offboardingUseCase) {
        this.offboardingUseCase = offboardingUseCase;
    }

    @PostMapping("/{userId}/offboard")
    public ApiResponse<Map<String, Object>> offboard(@PathVariable Long userId) {
        OffboardingUseCase.OffboardResult r = offboardingUseCase.offboard(userId);
        LOGGER.info("【离职回收】HTTP 触发 | userId={} | keysRevoked={} | teamsLeft={}",
                userId, r.apiKeysRevoked(), r.teamsLeft());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("userId", r.userId());
        data.put("accountDisabled", r.accountDisabled());
        data.put("apiKeysRevoked", r.apiKeysRevoked());
        data.put("teamsLeft", r.teamsLeft());
        data.put("ownerTeamsSkipped", r.ownerTeamsSkipped());
        return ApiResponse.success(data, TraceIdHolder.getOrCreate());
    }
}
