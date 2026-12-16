package com.airag.controller;

import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.framework.auth.service.ServiceTokenExchangeService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * N1：短效服务 Token 换取端点。
 *
 * <p>路径在 {@code /rag/auth/**} 下，由 SaTokenConfig 放行（不校验用户登录），
 * 本端点自行用 client 凭据鉴权。第三方系统换取短效 token 后用 {@code Authorization: Bearer}
 * 调用业务接口，内部用户 ID 由平台映射权威解析。</p>
 */
@RestController
@RequestMapping("/rag/auth/service-token")
public class ServiceTokenController {

    private final ServiceTokenExchangeService exchangeService;

    public ServiceTokenController(ServiceTokenExchangeService exchangeService) {
        this.exchangeService = exchangeService;
    }

    @PostMapping("/exchange")
    public ApiResponse<Map<String, Object>> exchange(@RequestBody Map<String, String> body) {
        String clientId = body.get("clientId");
        String clientSecret = body.get("clientSecret");
        String externalUserId = body.get("externalUserId");
        if (isBlank(clientId) || isBlank(clientSecret) || isBlank(externalUserId)) {
            return ApiResponse.fail("400", "clientId/clientSecret/externalUserId are required",
                    TraceIdHolder.getOrCreate());
        }
        try {
            ServiceTokenExchangeService.ExchangeResult result =
                    exchangeService.exchange(clientId, clientSecret, externalUserId);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("accessToken", result.accessToken());
            data.put("tokenType", result.tokenType());
            data.put("expiresIn", result.expiresIn());
            data.put("systemId", result.systemId());
            data.put("internalUserId", result.internalUserId());
            return ApiResponse.success(data, TraceIdHolder.getOrCreate());
        } catch (ServiceTokenExchangeService.ExchangeException e) {
            return ApiResponse.fail(e.code, e.getMessage(), TraceIdHolder.getOrCreate());
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
