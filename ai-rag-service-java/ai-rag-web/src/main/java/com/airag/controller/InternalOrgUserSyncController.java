package com.airag.controller;

import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.domain.identity.dto.OrgUserSyncCommand;
import com.airag.domain.identity.service.OrgUserSyncUseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A2/A4：组织用户同步内部端点（供 SSO/HR 回调或同步任务调用）。
 *
 * <p>内网 {@code /internal/**} 路径，按 user_code 幂等 upsert，不覆盖本地密码与状态。
 * 本期只提供幂等写入能力，具体 IdP 客户端（SID/CAS）由外围对接，不做 SCIM 协议。</p>
 */
@RestController
@RequestMapping("/internal/rag/org-users")
public class InternalOrgUserSyncController {

    private static final Logger LOGGER = LoggerFactory.getLogger(InternalOrgUserSyncController.class);

    private final OrgUserSyncUseCase syncUseCase;

    public InternalOrgUserSyncController(OrgUserSyncUseCase syncUseCase) {
        this.syncUseCase = syncUseCase;
    }

    @PostMapping("/sync")
    public ApiResponse<Map<String, Object>> sync(@RequestBody List<OrgUserSyncCommand> users) {
        if (users == null || users.isEmpty()) {
            return ApiResponse.fail("400", "users must not be empty", TraceIdHolder.getOrCreate());
        }
        int created = 0;
        int updated = 0;
        List<Long> ids = new ArrayList<>();
        for (OrgUserSyncCommand cmd : users) {
            OrgUserSyncUseCase.SyncResult r = syncUseCase.sync(cmd);
            ids.add(r.userId());
            if (r.created()) {
                created++;
            } else {
                updated++;
            }
        }
        LOGGER.info("【组织同步】批次完成 | total={} | created={} | updated={}", users.size(), created, updated);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", users.size());
        result.put("created", created);
        result.put("updated", updated);
        result.put("userIds", ids);
        return ApiResponse.success(result, TraceIdHolder.getOrCreate());
    }
}
