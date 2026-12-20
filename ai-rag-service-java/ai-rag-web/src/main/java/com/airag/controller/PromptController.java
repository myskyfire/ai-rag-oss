package com.airag.controller;
import com.airag.application.kb.KnowledgeBaseQueryUseCase;
import com.airag.application.prompt.PromptLifecycleService; import com.airag.common.constant.ErrorCodes; import com.airag.common.exception.BizException; import com.airag.common.response.ApiResponse; import com.airag.common.response.PageVO; import com.airag.common.trace.TraceIdHolder; import com.airag.domain.kb.vo.KnowledgeBaseSummaryVO; import com.airag.framework.auth.service.PermissionHelper; import java.util.ArrayList; import java.util.List; import org.springframework.web.bind.annotation.*;
/** Prompt 管理仅 HTTP 管理面提供，不暴露 MCP 工具。 */
@RestController @RequestMapping("/rag/prompts") public class PromptController { private final PromptLifecycleService service; private final KnowledgeBaseQueryUseCase kbQuery; public PromptController(PromptLifecycleService s,KnowledgeBaseQueryUseCase k){service=s;kbQuery=k;} private void admin(){if(!PermissionHelper.isTeamAdmin())throw new BizException(ErrorCodes.FORBIDDEN,"仅管理员可管理 Prompt");}
/** 模板列表：平台 admin 看全部，团队管理员仅本团队知识库的模板。 */
@GetMapping public ApiResponse<?> list(){admin();java.util.List<Long> kbIds=null;if(!PermissionHelper.isPlatformAdmin()){Long teamId=PermissionHelper.getCurrentUserTeamId();if(teamId==null)return ApiResponse.success(java.util.List.of(),TraceIdHolder.getOrCreate());PageVO<KnowledgeBaseSummaryVO> page=kbQuery.listPage(teamId,null,null,null,1,500);kbIds=new ArrayList<>();for(KnowledgeBaseSummaryVO kb:page.getList())kbIds.add(kb.getId());}return ApiResponse.success(service.listTemplates(kbIds),TraceIdHolder.getOrCreate());}
@PostMapping public ApiResponse<?> create(@RequestBody PromptTemplateRequest r){admin();return ApiResponse.success(service.createTemplate(r.promptKey,r.kbId,PermissionHelper.getCurrentUserId()),TraceIdHolder.getOrCreate());}
@GetMapping("/{id}") public ApiResponse<?> get(@PathVariable Long id){admin();return ApiResponse.success(service.template(id),TraceIdHolder.getOrCreate());}
@GetMapping("/{id}/versions") public ApiResponse<?> versions(@PathVariable Long id){admin();return ApiResponse.success(service.versions(id),TraceIdHolder.getOrCreate());}
@PostMapping("/{id}/versions") public ApiResponse<?> version(@PathVariable Long id,@RequestBody PromptVersionRequest r){admin();return ApiResponse.success(service.addVersion(id,r.content,r.changeReason,PermissionHelper.getCurrentUserId()),TraceIdHolder.getOrCreate());}
@PostMapping("/{id}/activate") public ApiResponse<Void> activate(@PathVariable Long id,@RequestBody ActivateRequest r){admin();service.activate(r.kbId,id,PermissionHelper.getCurrentUserId());return ApiResponse.success(null,TraceIdHolder.getOrCreate());}
public static class PromptTemplateRequest {private String promptKey;private Long kbId;public void setPromptKey(String v){promptKey=v;}public void setKbId(Long v){kbId=v;}}
public static class PromptVersionRequest {private String content,changeReason;public void setContent(String v){content=v;}public void setChangeReason(String v){changeReason=v;}}
public static class ActivateRequest {private Long kbId;public void setKbId(Long v){kbId=v;}}
}
