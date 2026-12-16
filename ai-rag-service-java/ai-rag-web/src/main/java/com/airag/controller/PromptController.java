package com.airag.controller;
import com.airag.application.prompt.PromptLifecycleService; import com.airag.common.constant.ErrorCodes; import com.airag.common.exception.BizException; import com.airag.common.response.ApiResponse; import com.airag.common.trace.TraceIdHolder; import com.airag.framework.auth.service.PermissionHelper; import org.springframework.web.bind.annotation.*;
/** Prompt 管理仅 HTTP 管理面提供，不暴露 MCP 工具。 */
@RestController @RequestMapping("/rag/prompts") public class PromptController { private final PromptLifecycleService service; public PromptController(PromptLifecycleService s){service=s;} private void admin(){if(!PermissionHelper.isAdmin())throw new BizException(ErrorCodes.FORBIDDEN,"仅管理员可管理 Prompt");}
@PostMapping public ApiResponse<?> create(@RequestBody PromptTemplateRequest r){admin();return ApiResponse.success(service.createTemplate(r.promptKey,r.kbId,PermissionHelper.getCurrentUserId()),TraceIdHolder.getOrCreate());}
@GetMapping("/{id}") public ApiResponse<?> get(@PathVariable Long id){admin();return ApiResponse.success(service.template(id),TraceIdHolder.getOrCreate());}
@GetMapping("/{id}/versions") public ApiResponse<?> versions(@PathVariable Long id){admin();return ApiResponse.success(service.versions(id),TraceIdHolder.getOrCreate());}
@PostMapping("/{id}/versions") public ApiResponse<?> version(@PathVariable Long id,@RequestBody PromptVersionRequest r){admin();return ApiResponse.success(service.addVersion(id,r.content,r.changeReason,PermissionHelper.getCurrentUserId()),TraceIdHolder.getOrCreate());}
@PostMapping("/{id}/activate") public ApiResponse<Void> activate(@PathVariable Long id,@RequestBody ActivateRequest r){admin();service.activate(r.kbId,id,PermissionHelper.getCurrentUserId());return ApiResponse.success(null,TraceIdHolder.getOrCreate());}
public static class PromptTemplateRequest {private String promptKey;private Long kbId;public void setPromptKey(String v){promptKey=v;}public void setKbId(Long v){kbId=v;}}
public static class PromptVersionRequest {private String content,changeReason;public void setContent(String v){content=v;}public void setChangeReason(String v){changeReason=v;}}
public static class ActivateRequest {private Long kbId;public void setKbId(Long v){kbId=v;}}
}
