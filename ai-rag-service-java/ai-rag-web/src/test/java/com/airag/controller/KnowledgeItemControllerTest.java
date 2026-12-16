//package com.airag.controller;
//
//import com.airag.application.item.KnowledgeItemQueryUseCase;
//import com.airag.application.item.KnowledgeItemTaskCallbackUseCase;
//import com.airag.application.item.KnowledgeItemWriteUseCase;
//import com.airag.common.response.ApiResponse;
//import com.airag.common.trace.TraceIdHolder;
//import com.airag.controller.request.CreateKnowledgeItemRequest;
//import com.airag.domain.item.service.KnowledgeItemDomainService;
//import com.airag.domain.item.vo.AsyncOperationResultVO;
//import com.airag.domain.item.vo.KnowledgeItemDetailVO;
//import com.airag.domain.preset.PresetRegistry;
//import com.airag.infrastructure.gateway.PythonServiceGateway;
//import com.airag.infrastructure.repository.IndexOutboxEventRepository;
//import com.airag.infrastructure.repository.KnowledgeBaseRepository;
//import com.airag.infrastructure.repository.KnowledgeItemRepository;
//import com.airag.infrastructure.repository.TaskRepository;
//import java.util.ArrayList;
//import java.util.List;
//import java.util.Map;
//import org.junit.After;
//import org.junit.Assert;
//import org.junit.Before;
//import org.junit.Test;
//import org.mockito.Mockito;
//import org.springframework.mock.web.MockMultipartFile;
//
//public class KnowledgeItemControllerTest {
//
//    private KnowledgeItemController knowledgeItemController;
//
//    @Before
//    public void setUp() {
//        KnowledgeBaseRepository knowledgeBaseRepository = new KnowledgeBaseRepository();
//        knowledgeBaseRepository.clear();
//        knowledgeBaseRepository.seedKnowledgeBase(1L, "default_kb", "默认知识库", "ACTIVE", 1001L);
//        PythonServiceGateway pythonServiceGateway = Mockito.mock(PythonServiceGateway.class);
//        com.airag.domain.item.dto.TaskTriggerResult triggerResult = new com.airag.domain.item.dto.TaskTriggerResult();
//        triggerResult.setMode("direct");
//        triggerResult.setTriggeredCount(Integer.valueOf(1));
//        triggerResult.setResults(new ArrayList<Map<String, Object>>());
//        Mockito.when(pythonServiceGateway.triggerTask(Mockito.anyMap())).thenReturn(triggerResult);
//        KnowledgeItemDomainService domainService = new KnowledgeItemDomainService(
//            knowledgeBaseRepository,
//            new KnowledgeItemRepository(),
//            new TaskRepository(),
//            new IndexOutboxEventRepository(),
//            pythonServiceGateway,
//            null, // MinioGateway — not needed for unit test, uploads will fail
//            new PresetRegistry()
//        );
//        knowledgeItemController = new KnowledgeItemController(
//            new KnowledgeItemWriteUseCase(domainService),
//            new KnowledgeItemQueryUseCase(domainService)
//        );
//    }
//
//    @After
//    public void tearDown() {
//        TraceIdHolder.clear();
//    }
//
//    @Test
//    public void shouldCreateUploadedItemAndQueryDetail() {
//        CreateKnowledgeItemRequest request = new CreateKnowledgeItemRequest();
//        request.setKbId(1L);
//        request.setItemTitle("交换机配置指南");
//        request.setKnowledgeType("document");
//        request.setSourceType("upload");
//        request.setDescription("用于明天联调");
//        MockMultipartFile file = new MockMultipartFile(
//            "file",
//            "guide.docx",
//            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
//            "demo-content".getBytes()
//        );
//
//        ApiResponse<AsyncOperationResultVO> createResponse = knowledgeItemController.create(request, file);
//        Long itemId = createResponse.getData().getResourceId();
//        ApiResponse<KnowledgeItemDetailVO> queryResponse = knowledgeItemController.get(itemId);
//
//        Assert.assertEquals("0", createResponse.getCode());
//        Assert.assertEquals("accepted", createResponse.getData().getRequestStatus());
//        Assert.assertEquals("guide.docx", queryResponse.getData().getFileName());
//        Assert.assertEquals("processing", queryResponse.getData().getItemStatus());
//    }
//
//    @Test
//    public void shouldListKnowledgeItemsByKnowledgeBase() {
//        CreateKnowledgeItemRequest request = new CreateKnowledgeItemRequest();
//        request.setKbId(1L);
//        request.setItemTitle("交换机配置指南");
//        request.setKnowledgeType("document");
//        request.setSourceType("upload");
//        MockMultipartFile file = new MockMultipartFile("file", "guide.docx", "application/pdf", "demo".getBytes());
//        knowledgeItemController.create(request, file);
//
//        ApiResponse<List<KnowledgeItemDetailVO>> response = knowledgeItemController.list(1L);
//
//        Assert.assertEquals("0", response.getCode());
//        Assert.assertEquals(1, response.getData().size());
//    }
//}