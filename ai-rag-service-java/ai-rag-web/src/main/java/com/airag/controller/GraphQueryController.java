package com.airag.controller;

import com.airag.application.graph.GraphQueryUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.controller.request.GraphQueryRequest;
import com.airag.domain.graph.dto.GraphQueryCommand;
import com.airag.domain.graph.vo.GraphQueryResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 通用图谱分析查询入口。浏览器仅通过 Java 控制面访问，不能直接请求 Python 或 Neo4j。
 */
@RestController
@RequestMapping("/rag/graph-query")
public class GraphQueryController {

    private final GraphQueryUseCase graphQueryUseCase;

    public GraphQueryController(GraphQueryUseCase graphQueryUseCase) {
        this.graphQueryUseCase = graphQueryUseCase;
    }

    @PostMapping
    public ApiResponse<GraphQueryResponse> query(@Valid @RequestBody GraphQueryRequest request) {
        GraphQueryCommand command = new GraphQueryCommand();
        command.setQuery(request.getQuery());
        command.setKbId(request.getKbId());
        command.setSourceKind(request.getSourceKind());
        command.setSourceNamespace(request.getSourceNamespace());
        command.setScope(request.getScope());
        command.setAnalysisGoal(request.getAnalysisGoal());
        command.setAudienceRole(request.getAudienceRole());
        command.setMode(request.getMode());
        command.setNeedAnswer(request.getNeedAnswer());
        command.setNeedEvidence(request.getNeedEvidence());
        command.setMaxHops(request.getMaxHops());
        command.setNodeLimit(request.getNodeLimit());
        command.setEdgeLimit(request.getEdgeLimit());
        command.setPathLimit(request.getPathLimit());
        command.setEvidenceLimit(request.getEvidenceLimit());
        command.setAllowedRelations(request.getAllowedRelations());
        return ApiResponse.success(graphQueryUseCase.query(command), TraceIdHolder.getOrCreate());
    }

    /** 实体名补全：供前端图谱预设问法选择实体（只增不改契约）。 */
    @GetMapping("/entities")
    public ApiResponse<List<Map<String, Object>>> entities(@RequestParam Long kbId,
                                                           @RequestParam(required = false) String keyword) {
        return ApiResponse.success(graphQueryUseCase.listEntityNames(kbId, keyword), TraceIdHolder.getOrCreate());
    }
}
