package com.airag.application.structuredsource.core;

import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.SerializationFeature;
import com.airag.application.item.KnowledgeItemWriteUseCase;
import com.airag.application.relationship.RelationshipSourceUseCase;
import com.airag.application.structuredsource.api.StructuredSourcePublishCommand;
import com.airag.application.structuredsource.model.StructuredSourceEntityProjection;
import com.airag.application.structuredsource.model.StructuredSourceProjection;
import com.airag.application.structuredsource.model.StructuredSourcePublishContext;
import com.airag.application.structuredsource.model.StructuredSourceRelationProjection;
import com.airag.application.structuredsource.model.StructuredSourceScope;
import com.airag.application.structuredsource.model.StructuredSourceTemplateKey;
import com.airag.application.structuredsource.spi.StructuredSourceTemplate;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.exception.HttpStatusBizException;
import com.airag.infrastructure.entity.StructuredSourceGrantEntity;
import com.airag.infrastructure.entity.StructuredSourcePublicationEntity;
import com.airag.infrastructure.entity.StructuredSourcePublicationItemEntity;
import com.airag.infrastructure.repository.StructuredSourceGrantRepository;
import com.airag.infrastructure.repository.StructuredSourcePublicationItemRepository;
import com.airag.infrastructure.repository.StructuredSourcePublicationRepository;
import com.airag.domain.item.dto.CreateKnowledgeItemCommand;
import com.airag.domain.item.vo.AsyncOperationResultVO;
import com.airag.infrastructure.gateway.PythonServiceGateway;
import com.airag.infrastructure.gateway.RelationshipSyncRunContext;
import com.airag.common.trace.TraceIdHolder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 已登记结构化来源的通用发布编排器，不承载任何来源领域语义。
 *
 * <p>负责按“授权校验、确定性投影、持久化幂等认领、正文任务创建、声明图首次同步”的顺序
 * 驱动发布生命周期。正文索引和 Chunk 创建为异步过程，因此声明关系已同步不代表正文锚点已完成；
 * 后续状态汇总和补锚由回调及独立调度器处理。</p>
 */
@Component
public class StructuredSourcePublishUseCase {

    private final StructuredSourceGrantRepository grantRepository;
    private final StructuredSourceTemplateRegistry templateRegistry;
    private final StructuredSourceScopeRefFactory scopeRefFactory;
    private final StructuredSourceItemAssembler itemAssembler;
    private final KnowledgeItemWriteUseCase knowledgeItemWriteUseCase;
    private final PythonServiceGateway pythonServiceGateway;
    private final RelationshipSourceUseCase relationshipSourceUseCase;
    private final StructuredSourcePublicationIdempotencyService idempotencyService;
    private final StructuredSourcePublicationRepository publicationRepository;
    private final StructuredSourcePublicationItemRepository publicationItemRepository;
    private final ObjectMapper objectMapper = JsonMapper.builder()
            .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true).build();

    public StructuredSourcePublishUseCase(StructuredSourceGrantRepository grantRepository,
                                          StructuredSourceTemplateRegistry templateRegistry,
                                          StructuredSourceScopeRefFactory scopeRefFactory,
                                          StructuredSourceItemAssembler itemAssembler,
                                          KnowledgeItemWriteUseCase knowledgeItemWriteUseCase,
                                          PythonServiceGateway pythonServiceGateway,
                                          RelationshipSourceUseCase relationshipSourceUseCase,
                                          StructuredSourcePublicationIdempotencyService idempotencyService,
                                          StructuredSourcePublicationRepository publicationRepository,
                                          StructuredSourcePublicationItemRepository publicationItemRepository) {
        this.grantRepository = grantRepository;
        this.templateRegistry = templateRegistry;
        this.scopeRefFactory = scopeRefFactory;
        this.itemAssembler = itemAssembler;
        this.knowledgeItemWriteUseCase = knowledgeItemWriteUseCase;
        this.pythonServiceGateway = pythonServiceGateway;
        this.relationshipSourceUseCase = relationshipSourceUseCase;
        this.idempotencyService = idempotencyService;
        this.publicationRepository = publicationRepository;
        this.publicationItemRepository = publicationItemRepository;
    }

    /**
     * 发布一个已登记来源的受控结构化快照。
     *
     * <p>模板投影必须在认领发布所有权之前完成，以保证无效输入不会创建正文任务或图谱副作用。
     * 数据库认领成功后，本方法持久化受控 manifest 与逐实体任务映射；同一幂等范围内的已完成
     * 请求返回已保存的响应，处理中或摘要不一致的请求由调用方转换为 {@code 409}。</p>
     *
     * @param command 控制层基于已认证上游身份构造的发布命令
     * @return 发布状态、正文任务和声明关系同步报告
     */
    @Transactional
    public Map<String, Object> publish(StructuredSourcePublishCommand command) {
        validateCommand(command);
        StructuredSourceGrantEntity grant = grantRepository.findEnabled(
                command.getSourceSystemId(), command.getSourceType(), command.getKbCode(),
                command.getTemplateId(), command.getTemplateVersion(), command.getInputFormat());
        if (grant == null || !matchesPrefix(command.getSourceRef(), grant.getSourceRefPrefix())) {
            throw new BizException(ErrorCodes.FORBIDDEN, "Structured source is not granted for this knowledge base");
        }
        StructuredSourceTemplate template = templateRegistry.resolve(new StructuredSourceTemplateKey(
                command.getTemplateId(), command.getTemplateVersion(), command.getInputFormat()));
        if (!grant.getSourceNamespace().equals(template.sourceNamespace())) {
            throw new BizException(ErrorCodes.FORBIDDEN, "Structured source namespace is not authorized");
        }
        StructuredSourceScope scope = scopeRefFactory.create(command.getKbId(), command.getKbCode(),
                command.getSourceSystemId(), template.sourceNamespace(), command.getSourceRef());
        StructuredSourcePublishContext context = new StructuredSourcePublishContext(command.getKbId(),
                command.getKbCode(), command.getSourceSystemId(), command.getSourceType(), command.getSourceRef(), scope);
        // 投影仅作纯输入校验；在获得发布所有权前绝不创建正文、任务或图谱副作用。
        StructuredSourceProjection projection = template.project(context, command.getContent());
        StructuredSourcePublicationRepository.ClaimResult claim = idempotencyService.claim(command,
                template.sourceNamespace());
        if (claim.status() == StructuredSourcePublicationRepository.ClaimStatus.CONFLICT) {
            throw conflict("Idempotency-Key is already bound to a different structured publish request");
        }
        if (claim.status() == StructuredSourcePublicationRepository.ClaimStatus.PROCESSING) {
            throw conflict("Structured publish is already processing for this Idempotency-Key");
        }
        if (claim.status() == StructuredSourcePublicationRepository.ClaimStatus.DUPLICATE) {
            return replay(claim.publication());
        }

        StructuredSourcePublicationEntity publication = claim.publication();
        Map<String, Object> manifest = manifest(context, projection);
        try {
            publication.setManifestJson(objectMapper.writeValueAsString(manifest));
            publication.setBodyStatus("pending");
            publication.setRelationshipStatus("pending");
            publication.setAnchorStatus("pending");
            publicationRepository.update(publication);

            List<Map<String, Object>> items = createItems(command, context, projection, publication);
            publication.setBodyStatus(items.isEmpty() ? "completed" : "accepted");
            Map<String, Object> relationshipReport = syncRelationshipSource(command.getKbId(), manifest);
            boolean relationshipAccepted = Boolean.TRUE.equals(relationshipReport.get("accepted"));
            int unanchored = integerValue(relationshipReport.get("unanchored_entities"));
            publication.setRelationshipStatus(relationshipAccepted ? "synced" : "failed");
            publication.setAnchorStatus(!relationshipAccepted ? "failed" : unanchored > 0 ? "pending" : "synced");
            boolean fullyAccepted = relationshipAccepted && unanchored == 0
                    && "completed".equals(publication.getBodyStatus());
            publication.setPublicationStatus(fullyAccepted ? "accepted" : "partial");
            if (fullyAccepted) {
                publication.setGraphNextRetryAt(null);
                publication.setCompletedAt(java.time.LocalDateTime.now());
            } else {
                publication.setGraphNextRetryAt("completed".equals(publication.getBodyStatus())
                        ? java.time.LocalDateTime.now() : null);
            }
            Map<String, Object> response = response(command, publication, items, relationshipReport, false);
            publication.setResponseJson(objectMapper.writeValueAsString(response));
            publicationRepository.update(publication);
            notifyCreatedTasksAfterCommit(items);
            return response;
        } catch (RuntimeException exception) {
            failPublication(publication, exception.getMessage());
            throw exception;
        } catch (Exception exception) {
            failPublication(publication, "Structured source publication failed");
            throw new IllegalStateException("Unable to persist structured source publication", exception);
        }
    }

    /**
     * 在事务提交后通知 Python 消费正文任务，避免消费者读取到尚未提交的 item、任务或发布映射。
     *
     * @param items 本次创建的对外任务视图
     */
    private void notifyCreatedTasksAfterCommit(List<Map<String, Object>> items) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            notifyCreatedTasks(items);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                notifyCreatedTasks(items);
            }
        });
    }

    private void notifyCreatedTasks(List<Map<String, Object>> items) {
        for (Map<String, Object> item : items) {
            Object task = item.get("task");
            if (task instanceof com.airag.domain.item.vo.AsyncTaskRefVO taskRef
                    && taskRef.getTaskCode() != null && !taskRef.getTaskCode().isBlank()) {
                pythonServiceGateway.notifyTask(taskRef.getTaskCode());
            }
        }
    }

    /**
     * 尝试首次同步声明图，并将受控报告落入关系来源历史。
     *
     * <p>图服务异常不得回滚已创建的正文任务；调用方据返回的失败报告将发布标记为可恢复的部分完成。</p>
     *
     * @param kbId 知识库 ID
     * @param manifest 服务端派生的声明图 manifest
     * @return Python 内部服务的受控同步报告
     */
    private Map<String, Object> syncRelationshipSource(Long kbId, Map<String, Object> manifest) {
        RelationshipSyncRunContext runContext = RelationshipSyncRunContext.create(TraceIdHolder.getOrCreate());
        try {
            Map<String, Object> report = pythonServiceGateway.syncRelationshipSource(manifest, false, runContext);
            relationshipSourceUseCase.record(kbId, manifest, report, runContext);
            return withRelationshipRunMetadata(report, runContext);
        } catch (Exception exception) {
            Map<String, Object> report = mapOf("accepted", false, "errors", List.of("relationship source sync failed"));
            relationshipSourceUseCase.record(kbId, manifest, report, runContext);
            return withRelationshipRunMetadata(report, runContext);
        }
    }

    private Map<String, Object> withRelationshipRunMetadata(
            Map<String, Object> report, RelationshipSyncRunContext runContext) {
        Map<String, Object> result = new LinkedHashMap<>(report);
        result.put("run_id", runContext.getRunId());
        result.put("trace_id", runContext.getTraceId());
        return result;
    }

    /**
     * 将已校验投影转为正文任务，并持久化实体身份、稳定 sourceRef 与任务号的恢复映射。
     *
     * <p>任务通知被显式延后至外层事务提交后，确保异步回调始终可以查询到对应的发布子项。</p>
     *
     * @param command 受控发布命令
     * @param context 服务端派生的来源范围
     * @param projection 模板产生的确定性投影
     * @param publication 已认领的发布记录
     * @return 对外返回的正文条目与任务视图
     */
    private List<Map<String, Object>> createItems(StructuredSourcePublishCommand command,
                                                   StructuredSourcePublishContext context,
                                                   StructuredSourceProjection projection,
                                                   StructuredSourcePublicationEntity publication) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (StructuredSourceEntityProjection entity : projection.entities()) {
            CreateKnowledgeItemCommand itemCommand = itemAssembler.assemble(command, context, entity,
                    projection.ingestionProfile());
            itemCommand.setDeferTaskNotification(true);
            AsyncOperationResultVO result = knowledgeItemWriteUseCase.createTextItem(itemCommand);
            StructuredSourcePublicationItemEntity item = new StructuredSourcePublicationItemEntity();
            item.setPublicationId(publication.getId());
            item.setExternalId(entity.externalId());
            item.setExternalType(entity.externalType());
            item.setEntitySourceRef(itemCommand.getSourceRef());
            item.setItemId(result.getResourceId());
            item.setTaskCode(result.getTask() == null ? null : result.getTask().getTaskCode());
            item.setTaskStatus(result.getTask() == null ? null : result.getTask().getTaskStatus());
            item.setBodyStatus("pending");
            item.setCreatedAt(java.time.LocalDateTime.now());
            item.setUpdatedAt(java.time.LocalDateTime.now());
            publicationItemRepository.insert(item);

            Map<String, Object> itemView = new LinkedHashMap<>();
            itemView.put("externalId", entity.externalId());
            itemView.put("externalType", entity.externalType());
            itemView.put("sourceRef", itemCommand.getSourceRef());
            itemView.put("requestStatus", result.getRequestStatus());
            itemView.put("itemId", result.getResourceId());
            itemView.put("task", result.getTask());
            items.add(itemView);
        }
        return items;
    }

    /**
     * 重放已完成发布的持久化公开响应，不重新创建正文、声明节点或关系。
     *
     * @param publication 幂等范围内已完成的发布记录
     * @return 原响应副本，并标注为重放
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> replay(StructuredSourcePublicationEntity publication) {
        if (publication.getResponseJson() == null || publication.getResponseJson().isBlank()) {
            throw conflict("Structured publish has no replayable response yet");
        }
        try {
            Map<String, Object> response = objectMapper.readValue(publication.getResponseJson(), Map.class);
            response.put("replayed", true);
            return response;
        } catch (Exception exception) {
            throw new IllegalStateException("Stored structured publish response is unavailable", exception);
        }
    }

    private Map<String, Object> response(StructuredSourcePublishCommand command,
                                         StructuredSourcePublicationEntity publication,
                                         List<Map<String, Object>> items,
                                         Map<String, Object> relationshipReport,
                                         boolean replayed) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("publicationId", publication.getId());
        response.put("sourceSystemId", command.getSourceSystemId());
        response.put("sourceRef", command.getSourceRef());
        response.put("idempotencyKey", command.getIdempotencyKey());
        response.put("templateId", command.getTemplateId());
        response.put("templateVersion", command.getTemplateVersion());
        response.put("publicationStatus", publication.getPublicationStatus());
        response.put("bodyStatus", publication.getBodyStatus());
        response.put("relationshipStatus", publication.getRelationshipStatus());
        response.put("anchorStatus", publication.getAnchorStatus());
        response.put("replayed", replayed);
        response.put("entityCount", items.size());
        response.put("items", items);
        response.put("relationshipReport", relationshipReport);
        return response;
    }

    private void failPublication(StructuredSourcePublicationEntity publication, String message) {
        publication.setPublicationStatus("failed");
        publication.setBodyStatus("failed");
        publication.setErrorSummary(message == null ? "Structured source publication failed"
                : message.substring(0, Math.min(1000, message.length())));
        publicationRepository.update(publication);
    }

    private HttpStatusBizException conflict(String message) {
        return new HttpStatusBizException(409, ErrorCodes.CONFLICT, message);
    }

    private int integerValue(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    /**
     * 从通用投影构造可重放的声明图 manifest。
     *
     * <p>实体正文和关系证据引用均由同一个服务端 scope 派生，版本号基于规范化实体与关系内容哈希，
     * 不接受模板或调用方覆盖来源边界。</p>
     *
     * @param context 服务端来源范围
     * @param projection 模板校验后的实体与关系投影
     * @return 仅含白名单字段的声明图 manifest
     */
    private Map<String, Object> manifest(StructuredSourcePublishContext context, StructuredSourceProjection projection) {
        List<Map<String, Object>> entities = new ArrayList<>();
        for (StructuredSourceEntityProjection entity : projection.entities()) {
            entities.add(mapOf("externalId", entity.externalId(), "externalType", entity.externalType(),
                    "name", entity.name(), "status", "PUBLISHED", "version", "1",
                    "sourceRef", context.scope().entitySourceRef(entity.externalId()), "contentHash", entity.contentHash()));
        }
        List<Map<String, Object>> relations = new ArrayList<>();
        for (StructuredSourceRelationProjection relation : projection.relations()) {
            relations.add(mapOf("fromExternalId", relation.fromExternalId(), "toExternalId", relation.toExternalId(),
                    "relation", relation.relation(), "impactDirection", relation.impactDirection(),
                    "sourceRef", context.scope().entitySourceRef(relation.fromExternalId()),
                    "evidenceRef", context.scope().entitySourceRef(relation.evidenceRef()), "version", "1"));
        }
        String version = "sha256:" + hash(mapOf("entities", entities, "relations", relations));
        return mapOf("schemaVersion", "1.0", "kbId", String.valueOf(context.kbId()),
                "sourceNamespace", context.scope().sourceNamespace(), "sourceRef", context.scope().sourceRef(),
                "version", version, "entities", entities, "relations", relations);
    }

    private void validateCommand(StructuredSourcePublishCommand command) {
        if (command.getKbId() == null || blank(command.getKbCode()) || blank(command.getSourceSystemId())
                || blank(command.getSourceType())
                || blank(command.getSourceRef()) || blank(command.getTemplateId()) || blank(command.getTemplateVersion())
                || blank(command.getInputFormat()) || blank(command.getIdempotencyKey()) || command.getContent() == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Structured source publish request is incomplete");
        }
    }

    private boolean matchesPrefix(String sourceRef, String prefix) {
        return prefix == null || prefix.isBlank() || sourceRef.startsWith(prefix);
    }

    private String hash(Object value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(objectMapper.writeValueAsString(value).getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder();
            for (byte item : digest) result.append(String.format("%02x", item));
            return result.toString();
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to hash structured source manifest", exception);
        }
    }

    private Map<String, Object> mapOf(Object... values) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int index = 0; index < values.length; index += 2) result.put(String.valueOf(values[index]), values[index + 1]);
        return result;
    }

    private boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
