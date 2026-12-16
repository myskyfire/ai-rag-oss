package com.airag.controller;

import com.airag.application.chatbot.websearch.WebSearchProviderRegistry;
import com.airag.application.chatbot.websearch.WebSearchProviderService;
import com.airag.application.chatbot.websearch.WebSearchProviderVO;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.framework.auth.service.PermissionHelper;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 联网搜索 Provider 管理接口（配置驱动，参考 WeKnora）。 */
@RestController
@RequestMapping("/rag/web-search")
public class WebSearchProviderController {

    private static final Logger log = LoggerFactory.getLogger(WebSearchProviderController.class);

    private final WebSearchProviderService service;
    private final WebSearchProviderRegistry registry;

    public WebSearchProviderController(WebSearchProviderService service,
                                       WebSearchProviderRegistry registry) {
        this.service = service;
        this.registry = registry;
    }

    private String currentUserId() {
        Long userId = PermissionHelper.getCurrentUserId();
        return userId == null ? null : String.valueOf(userId);
    }

    private ApiResponse<Object> unauthorized() {
        return ApiResponse.fail("401", "用户未登录", TraceIdHolder.getOrCreate());
    }

    /** 列出当前用户的 Provider 实例。 */
    @GetMapping("/providers")
    public ApiResponse<?> list() {
        String userId = currentUserId();
        if (userId == null) {
            return unauthorized();
        }
        return ApiResponse.success(service.list(userId), TraceIdHolder.getOrCreate());
    }

    /** 可用引擎类型（前端动态表单）。 */
    @GetMapping("/provider-types")
    public ApiResponse<?> types() {
        return ApiResponse.success(registry.listTypes(), TraceIdHolder.getOrCreate());
    }

    /** 新增 Provider。 */
    @PostMapping("/providers")
    public ApiResponse<?> create(@RequestBody WebSearchProviderService.Command cmd) {
        String userId = currentUserId();
        if (userId == null) {
            return unauthorized();
        }
        try {
            return ApiResponse.success(service.create(userId, cmd), TraceIdHolder.getOrCreate());
        } catch (IllegalArgumentException e) {
            return ApiResponse.fail("400", e.getMessage(), TraceIdHolder.getOrCreate());
        }
    }

    /** 更新 Provider（apiKey 留空表示不修改）。 */
    @PutMapping("/providers/{providerId}")
    public ApiResponse<?> update(@PathVariable String providerId,
                                 @RequestBody WebSearchProviderService.Command cmd) {
        String userId = currentUserId();
        if (userId == null) {
            return unauthorized();
        }
        try {
            return ApiResponse.success(service.update(userId, providerId, cmd), TraceIdHolder.getOrCreate());
        } catch (IllegalArgumentException e) {
            return ApiResponse.fail("400", e.getMessage(), TraceIdHolder.getOrCreate());
        }
    }

    /** 删除 Provider。 */
    @DeleteMapping("/providers/{providerId}")
    public ApiResponse<?> delete(@PathVariable String providerId) {
        String userId = currentUserId();
        if (userId == null) {
            return unauthorized();
        }
        boolean ok = service.delete(userId, providerId);
        return ok
            ? ApiResponse.success(Map.of("deleted", true), TraceIdHolder.getOrCreate())
            : ApiResponse.fail("404", "Provider 不存在", TraceIdHolder.getOrCreate());
    }

    /** 设为默认。 */
    @PostMapping("/providers/{providerId}/default")
    public ApiResponse<?> setDefault(@PathVariable String providerId) {
        String userId = currentUserId();
        if (userId == null) {
            return unauthorized();
        }
        try {
            service.setDefault(userId, providerId);
            return ApiResponse.success(Map.of("providerId", providerId), TraceIdHolder.getOrCreate());
        } catch (IllegalArgumentException e) {
            return ApiResponse.fail("400", e.getMessage(), TraceIdHolder.getOrCreate());
        }
    }

    /** 测试已保存实例的连通性。 */
    @PostMapping("/providers/{providerId}/test")
    public ApiResponse<?> test(@PathVariable String providerId) {
        String userId = currentUserId();
        if (userId == null) {
            return unauthorized();
        }
        boolean ok = service.test(userId, providerId);
        return ApiResponse.success(Map.of("success", ok), TraceIdHolder.getOrCreate());
    }

    /** 用未保存的原始参数测试连通性（新增前测试）。 */
    @PostMapping("/test")
    public ApiResponse<?> testRaw(@RequestBody WebSearchProviderService.Command cmd) {
        String userId = currentUserId();
        if (userId == null) {
            return unauthorized();
        }
        boolean ok = service.testRaw(cmd);
        return ApiResponse.success(Map.of("success", ok), TraceIdHolder.getOrCreate());
    }
}
