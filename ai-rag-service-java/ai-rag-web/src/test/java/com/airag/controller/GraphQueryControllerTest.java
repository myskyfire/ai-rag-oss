package com.airag.controller;

import com.airag.application.graph.GraphQueryUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.controller.request.GraphQueryRequest;
import com.airag.domain.graph.dto.GraphQueryCommand;
import com.airag.domain.graph.vo.GraphQueryResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GraphQueryControllerTest {

    @Mock
    private GraphQueryUseCase graphQueryUseCase;

    @Test
    void shouldForwardEveryPublishedGraphQueryField() {
        GraphQueryRequest request = new GraphQueryRequest();
        request.setQuery("变更 story-1 影响什么");
        request.setKbId(101L);
        request.setSourceKind("declared");
        request.setSourceNamespace("points-prd");
        request.setScope("knowledge_base");
        request.setAnalysisGoal("impact_range");
        request.setAudienceRole("tester");
        request.setMode("hybrid");
        request.setNeedAnswer(false);
        request.setNeedEvidence(false);
        request.setMaxHops(3);
        request.setNodeLimit(120);
        request.setEdgeLimit(220);
        request.setPathLimit(60);
        request.setEvidenceLimit(30);
        request.setAllowedRelations(List.of("dependsOn"));
        GraphQueryResponse expected = new GraphQueryResponse();
        when(graphQueryUseCase.query(any())).thenReturn(expected);

        ApiResponse<GraphQueryResponse> response = new GraphQueryController(graphQueryUseCase).query(request);

        assertEquals(expected, response.getData());
        ArgumentCaptor<GraphQueryCommand> command = ArgumentCaptor.forClass(GraphQueryCommand.class);
        verify(graphQueryUseCase).query(command.capture());
        assertEquals("变更 story-1 影响什么", command.getValue().getQuery());
        assertEquals(101L, command.getValue().getKbId());
        assertEquals("declared", command.getValue().getSourceKind());
        assertEquals("points-prd", command.getValue().getSourceNamespace());
        assertEquals("knowledge_base", command.getValue().getScope());
        assertEquals("impact_range", command.getValue().getAnalysisGoal());
        assertEquals("tester", command.getValue().getAudienceRole());
        assertEquals("hybrid", command.getValue().getMode());
        assertEquals(false, command.getValue().getNeedAnswer());
        assertEquals(false, command.getValue().getNeedEvidence());
        assertEquals(3, command.getValue().getMaxHops());
        assertEquals(120, command.getValue().getNodeLimit());
        assertEquals(220, command.getValue().getEdgeLimit());
        assertEquals(60, command.getValue().getPathLimit());
        assertEquals(30, command.getValue().getEvidenceLimit());
        assertEquals(List.of("dependsOn"), command.getValue().getAllowedRelations());
    }
}
