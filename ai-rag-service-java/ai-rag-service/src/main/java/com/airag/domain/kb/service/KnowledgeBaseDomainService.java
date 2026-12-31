package com.airag.domain.kb.service;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.PageVO;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.airag.domain.item.service.KnowledgeItemDomainService;
import com.airag.domain.kb.dto.CreateKnowledgeBaseCommand;
import com.airag.domain.kb.dto.UpdateKnowledgeBaseCommand;
import com.airag.domain.kb.vo.KbConfigVO;
import com.airag.domain.kb.vo.KbMemberVO;
import com.airag.domain.kb.vo.KnowledgeBaseDetailVO;
import com.airag.domain.kb.vo.KnowledgeBaseSummaryVO;
import com.airag.domain.permission.service.AclVersionService;
import com.airag.domain.team.service.TeamAuthorizationService;
import com.airag.domain.team.service.TeamDomainService;
import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.repository.UserRepository;
import com.airag.infrastructure.entity.KbMemberEntity;
import com.airag.infrastructure.entity.KnowledgeBaseEntity;
import com.airag.infrastructure.entity.KnowledgeItemEntity;
import com.airag.infrastructure.entity.ModelEntity;
import com.airag.infrastructure.repository.FaqRepository;
import com.airag.infrastructure.repository.KnowledgeBaseRepository;
import com.airag.infrastructure.repository.KnowledgeItemRepository;
import com.airag.infrastructure.repository.ModelRepository;
import java.util.ArrayList;
import java.util.List;
import com.airag.domain.identity.service.UnifiedIdentityProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 知识库领域服务。
 *
 * <p>设计依据：{@code RAG知识库表结构详细设计.md} §kb_knowledge_base、{@code RAG接口设计文档（HTTP-MCP）.md} §5.1</p>
 * <p>Repository 返回 Entity，DomainService 做 Entity→VO 映射。</p>
 *
 * @author Copilot
 * @since 2026-06-23
 */
@Service
public class KnowledgeBaseDomainService {

    private static final Logger LOGGER = LoggerFactory.getLogger(KnowledgeBaseDomainService.class);

    /** 向量维度合法范围（与模型管理页 defaultDimension 校验一致）。 */
    private static final int MIN_EMBEDDING_DIMENSION = 1;
    private static final int MAX_EMBEDDING_DIMENSION = 8192;

    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final KnowledgeItemRepository knowledgeItemRepository;
    private final FaqRepository faqRepository;
    private final KnowledgeItemDomainService knowledgeItemDomainService;
    private final UnifiedIdentityProvider unifiedIdentityProvider;
    private final AclVersionService aclVersionService;
    private final TeamDomainService teamDomainService;
    private final TeamAuthorizationService teamAuthorizationService;
    private final UserRepository userRepository;
    private final ModelRepository modelRepository;

    public KnowledgeBaseDomainService(KnowledgeBaseRepository knowledgeBaseRepository,
                                      KnowledgeItemRepository knowledgeItemRepository,
                                      FaqRepository faqRepository,
                                      KnowledgeItemDomainService knowledgeItemDomainService,
                                      UnifiedIdentityProvider unifiedIdentityProvider,
                                      AclVersionService aclVersionService,
                                      TeamDomainService teamDomainService,
                                      TeamAuthorizationService teamAuthorizationService,
                                      UserRepository userRepository,
                                      ModelRepository modelRepository) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.knowledgeItemRepository = knowledgeItemRepository;
        this.faqRepository = faqRepository;
        this.knowledgeItemDomainService = knowledgeItemDomainService;
        this.unifiedIdentityProvider = unifiedIdentityProvider;
        this.aclVersionService = aclVersionService;
        this.teamDomainService = teamDomainService;
        this.teamAuthorizationService = teamAuthorizationService;
        this.userRepository = userRepository;
        this.modelRepository = modelRepository;
    }

    /**
     * 构造新建知识库的默认模型配置。
     *
     * <p>模型配置唯一来源为模型管理页（kb_model 表），不再有配置文件兜底或固定 1024 维度兜底：
     * 优先默认 embedding 模型，其次第一个启用的 embedding 模型；无可用模型或模型未填写合法
     * defaultDimension 时直接抛出清晰业务异常，避免创建出注定无法向量检索的坏知识库。</p>
     */
    private JSONObject buildDefaultExtAttrs() {
        ModelEntity embedding = modelRepository.findDefaultByType("embedding");
        if (embedding == null) {
            List<ModelEntity> enabled = modelRepository.findByType("embedding");
            embedding = enabled.isEmpty() ? null : enabled.get(0);
        }
        if (embedding == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                    "尚未配置可用的 Embedding 模型，请先在「系统管理 → 模型管理」注册并启用 Embedding 模型（需填写向量维度）后再创建知识库");
        }
        int dimension = requireEmbeddingDimension(embedding);
        JSONObject extAttrs = new JSONObject();
        extAttrs.set("embeddingModel", embedding.getModelCode());
        extAttrs.set("embeddingDimension", dimension);
        LOGGER.info("【知识库】默认 embedding 模型 | model={} | dim={}", embedding.getModelCode(), dimension);
        return extAttrs;
    }

    /**
     * 解析并校验 KB 所选的 Embedding 模型：必须存在、已启用、类型为 embedding 且填写了合法 defaultDimension。
     */
    private ModelEntity requireEnabledEmbeddingModel(String modelCode) {
        if (modelCode == null || modelCode.isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                    "知识库必须选择 Embedding 模型，请到模型管理页配置后重新选择");
        }
        ModelEntity model = modelRepository.findByCode(modelCode);
        if (model == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                    "所选 Embedding 模型不存在: " + modelCode + "，请到模型管理页确认模型配置");
        }
        if (model.getIsEnabled() == null || model.getIsEnabled() != 1) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                    "所选 Embedding 模型已停用: " + modelCode + "，请先启用或在模型管理页选择其他模型");
        }
        if (!"embedding".equals(model.getModelType())) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                    "模型 " + modelCode + " 类型为 " + model.getModelType() + "，不能作为知识库 Embedding 模型");
        }
        return model;
    }

    private static int requireEmbeddingDimension(ModelEntity model) {
        Integer dimension = model.getDefaultDimension();
        if (dimension == null || dimension < MIN_EMBEDDING_DIMENSION || dimension > MAX_EMBEDDING_DIMENSION) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                    "Embedding 模型 " + model.getModelCode() + " 未配置合法的向量维度（defaultDimension，范围 "
                            + MIN_EMBEDDING_DIMENSION + "~" + MAX_EMBEDDING_DIMENSION + "），请先到模型管理页补齐");
        }
        return dimension;
    }

    /**
     * 创建知识库。
     *
     * @param command 创建命令
     * @return 新建的知识库详情
     */
    public KnowledgeBaseDetailVO create(CreateKnowledgeBaseCommand command) {
        if (knowledgeBaseRepository.existsByCode(command.getKbCode())) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Knowledge base code already exists");
        }

        // 归属规则（按"当前工作空间的 owner 是不是我"分两类）：
        //   ① 当前空间 owner 不是我 —— 别人的空间：只能建团队库，强制归属当前空间，忽略前端传参。
        //   ② 当前空间 owner 是我 —— 本人空间：可选个人库或团队库；团队库归属的团队也必须是本人 owner。
        // 无登录身份的跨系统调用（currentUserId==null）保留旧逻辑，信任 command 传参。
        Long currentUserId = unifiedIdentityProvider.getCurrentUserId();
        Long ownerId = command.getOwnerId();
        String kbType;
        Long teamId;

        if (currentUserId != null) {
            Long workspaceTeamId = unifiedIdentityProvider.getCurrentTeamId();
            if (workspaceTeamId == null) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "未能识别当前工作空间，请先切换到一个团队或个人空间");
            }
            boolean iOwnWorkspace = teamDomainService.isOwner(workspaceTeamId, currentUserId);
            if (!iOwnWorkspace) {
                // ① 别人的空间：强制团队库 + 归属当前空间，前端无权选类型/团队。
                // fail-closed：必须是在册成员（能切换进来正常都是成员，双重保险）。
                if (!teamDomainService.isCurrentUserMember(workspaceTeamId)) {
                    throw new BizException(ErrorCodes.FORBIDDEN, "你不是当前工作空间的成员，无法在此创建知识库");
                }
                kbType = "team";
                teamId = workspaceTeamId;
                ownerId = currentUserId; // 建库者本人为 owner，团队治理权另按角色判定
            } else {
                // ② 本人空间：可选个人库 / 团队库
                String requested = command.getKbType();
                boolean wantPersonal = "personal".equalsIgnoreCase(requested);
                if (wantPersonal) {
                    // 个人库 -> 归本人个人空间锚点（sys_user.team_id），与当前在哪个本人空间无关
                    Long personalTeamId = resolvePersonalTeamId(currentUserId);
                    if (personalTeamId == null) {
                        throw new BizException(ErrorCodes.SYSTEM_ERROR,
                                "当前用户尚无个人空间，请联系管理员初始化后再创建个人知识库");
                    }
                    kbType = "personal";
                    teamId = personalTeamId;
                    ownerId = currentUserId; // 个人库 owner 恒为本人
                } else {
                    // 团队库 -> 归属必须是本人 owner 的【协作团队】。
                    // 注册时自动生成的个人空间不是团队，不能作为团队库归属（要协作请另建团队）；
                    // 前端下拉已隐藏个人空间，这里做服务端 fail-closed，防绕过前端直接传 personal teamId。
                    Long targetTeamId = command.getTeamId() != null ? command.getTeamId() : workspaceTeamId;
                    if (teamDomainService.isPersonalTeamById(targetTeamId)) {
                        throw new BizException(ErrorCodes.BAD_REQUEST,
                                "个人空间不能作为团队知识库的归属，请先创建一个协作团队");
                    }
                    if (!teamDomainService.isOwner(targetTeamId, currentUserId)) {
                        throw new BizException(ErrorCodes.FORBIDDEN, "团队知识库只能建在你自己拥有的团队空间");
                    }
                    kbType = "team";
                    teamId = targetTeamId;
                    if (ownerId == null) {
                        ownerId = currentUserId;
                    }
                }
            }
        } else {
            // 跨系统调用：沿用 command 传参（含 project -> team 归一）
            kbType = command.getKbType() != null ? command.getKbType() : "team";
            if ("project".equalsIgnoreCase(kbType)) {
                kbType = "team";
            }
            teamId = command.getTeamId();
        }

        KnowledgeBaseEntity entity = new KnowledgeBaseEntity();
        entity.setKbCode(command.getKbCode());
        entity.setKbName(command.getKbName());
        entity.setKbType(kbType);
        entity.setTeamId(teamId);
        entity.setVisibilityScope(command.getVisibilityScope() != null ? command.getVisibilityScope() : deriveDefaultVisibility(kbType));
        entity.setOwnerId(ownerId);
        entity.setDescription(command.getDescription());
        entity.setStatus("active");
        entity.setCreatedBy(ownerId);
        entity.setParentId(command.getParentId() != null && command.getParentId() != 0L ? command.getParentId() : null);
        entity.setExtAttrs(buildDefaultExtAttrs().toString());
        entity.setSensitivityLevel(command.getSensitivityLevel() != null ? command.getSensitivityLevel() : "normal");
        KnowledgeBaseEntity saved = knowledgeBaseRepository.save(entity);

        // 将创建者自动加入成员表（owner 角色）
        if (ownerId != null) {
            try {
                knowledgeBaseRepository.addMember(saved.getId(), ownerId, "owner");
            } catch (Exception e) {
                LOGGER.warn("Failed to add creator as member: kbId={}, userId={}", saved.getId(), ownerId, e);
            }
        }

        LOGGER.info("【知识库】知识库已创建 | kbId={} | kbCode={} | kbType={}", saved.getId(), saved.getKbCode(), saved.getKbType());
        return toDetailVO(saved);
    }

    /**
     * 解析用户的个人空间标识（注册时自动创建的个人团队 id）。
     *
     * <p>取 {@code sys_user.teamId}——它在注册时写入且不被切换工作空间改写，是稳定的个人空间锚点；
     * 不能用当前身份的 teamId（那是"当前工作空间"，会被 switchTeam 改写）。</p>
     *
     * @return 用户个人团队 id；用户不存在或未初始化个人空间时返回 null
     */
    private Long resolvePersonalTeamId(Long userId) {
        UserEntity user = userRepository.findById(userId);
        return user == null ? null : user.getTeamId();
    }

    /**
     * 多条件分页查询，返回 PageVO（MyBatis-Plus Page）。
     */
    public PageVO<KnowledgeBaseSummaryVO> listByFilter(Long teamId, Long userId, String status, String keyword,
                                                         int pageNo, int pageSize) {
        return listByFilter(teamId, userId, status, keyword, null, null, pageNo, pageSize);
    }

    public PageVO<KnowledgeBaseSummaryVO> listByFilter(Long teamId, Long userId, String status, String keyword,
                                                         Long parentId, int pageNo, int pageSize) {
        return listByFilter(teamId, userId, status, keyword, parentId, null, pageNo, pageSize);
    }

    public PageVO<KnowledgeBaseSummaryVO> listByFilter(Long teamId, Long userId, String status, String keyword,
                                                         Long parentId, String kbType, int pageNo, int pageSize) {
        Page<KnowledgeBaseEntity> page = knowledgeBaseRepository.selectPageByFilter(teamId, userId, status, keyword, parentId, kbType, pageNo, pageSize);
        return PageVO.of(pageNo, pageSize, page.getTotal(), toSummaryVOList(page.getRecords()));
    }

    /**
     * 查询知识库简要列表。
     *
     * @return 简要列表
     */
    public List<KnowledgeBaseSummaryVO> listSummaries() {
        List<KnowledgeBaseEntity> entities = knowledgeBaseRepository.findAllSummaries();
        return toSummaryVOList(entities);
    }

    /**
     * 查询知识库详细列表。
     *
     * @return 详细列表
     */
    public List<KnowledgeBaseDetailVO> listDetails() {
        List<KnowledgeBaseEntity> entities = knowledgeBaseRepository.findAllDetails();
        return toDetailVOList(entities);
    }

    /**
     * 查询知识库详情（按 kbCode）。
     *
     * @param kbCode 知识库编码（全局唯一）
     * @return 详情 VO
     */
    public KnowledgeBaseDetailVO getByCode(String kbCode) {
        KnowledgeBaseEntity entity = knowledgeBaseRepository.findByCode(kbCode);
        if (entity == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Knowledge base not found");
        }
        KnowledgeBaseDetailVO detail = toDetailVO(entity);
        detail.setItemCount(knowledgeItemRepository.countByKbId(entity.getId()));
        return detail;
    }

    /**
     * 查询知识库详情（按 ID，向后兼容）。
     *
     * @param kbId 知识库 ID
     * @return 详情 VO
     */
    public KnowledgeBaseDetailVO getDetail(Long kbId) {
        KnowledgeBaseEntity entity = knowledgeBaseRepository.findById(kbId);
        if (entity == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Knowledge base not found");
        }
        KnowledgeBaseDetailVO detail = toDetailVO(entity);
        detail.setItemCount(knowledgeItemRepository.countByKbId(kbId));
        return detail;
    }

    /**
     * 更新知识库。
     *
     * @param kbId    知识库 ID
     * @param command 更新命令
     * @return 更新后的知识库详情
     */
    public KnowledgeBaseDetailVO update(Long kbId, UpdateKnowledgeBaseCommand command) {
        requireKbManage(kbId);
        knowledgeBaseRepository.updateMeta(kbId,
            command.getKbName(), command.getDescription(),
            command.getVisibilityScope(), command.getStatus(),
            command.getSensitivityLevel());
        KnowledgeBaseEntity entity = knowledgeBaseRepository.findById(kbId);
        LOGGER.info("【知识库】知识库已更新 | kbId={}", kbId);
        return toDetailVO(entity);
    }

    /**
     * 逻辑删除知识库。
     *
     * @param kbId 知识库 ID
     */
    public void delete(Long kbId) {
        requireKbManage(kbId);
        long itemCount = knowledgeItemRepository.countByKbId(kbId);
        if (itemCount > 0) {
            throw new BizException(ErrorCodes.BAD_REQUEST,
                    "知识库下还存在 " + itemCount + " 个文档，请先删除所有文档后再删除知识库");
        }
        knowledgeBaseRepository.softDelete(kbId);
        LOGGER.info("【知识库】知识库已删除 | kbId={}", kbId);
    }

    /**
     * 查询知识库配置（从 ext_attrs 解析）。
     *
     * @param kbId 知识库 ID
     * @return 配置 VO
     */
    public KbConfigVO getConfig(Long kbId) {
        if (!knowledgeBaseRepository.existsById(kbId)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Knowledge base not found");
        }
        String extAttrs = knowledgeBaseRepository.getConfigSnapshot(kbId);
        return parseConfig(extAttrs);
    }

    /**
     * 更新知识库配置。
     *
     * @param kbId   知识库 ID
     * @param config 新配置
     * @return 更新后的配置
     */
    public KbConfigVO updateConfig(Long kbId, KbConfigVO config) {
        requireKbManage(kbId);
        if (!knowledgeBaseRepository.existsById(kbId)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Knowledge base not found");
        }
        // 检测配置是否变更（仅 KB 级模型参数影响索引重建）
        String oldExt = knowledgeBaseRepository.getConfigSnapshot(kbId);
        KbConfigVO oldConfig = parseConfig(oldExt);
        // 向量维度 A 方案：维度只认模型管理页该 Embedding 模型的 defaultDimension。
        // 无论页面传什么维度（或未传），保存前按最终选用的模型强制同步，切模型后提示/触发 reindex。
        String targetEmbeddingModel = config.getEmbeddingModel() != null && !config.getEmbeddingModel().isBlank()
                ? config.getEmbeddingModel() : oldConfig.getEmbeddingModel();
        ModelEntity embeddingModel = requireEnabledEmbeddingModel(targetEmbeddingModel);
        int syncedDimension = requireEmbeddingDimension(embeddingModel);
        config.setEmbeddingModel(embeddingModel.getModelCode());
        config.setEmbeddingDimension(syncedDimension);
        boolean needsReindex = detectReindexNeeded(oldConfig, config);

        // 合并模式：在旧 extAttrs 基础上只更新 KbConfigVO 中的字段，
        // 保留 extAttrs 中 KbConfigVO 之外的字段（如 graphConfig）
        String newExt = configToJson(config, oldExt);
        knowledgeBaseRepository.saveExtAttrs(kbId, newExt);
        LOGGER.info("【知识库】配置已更新 | kbId={}", kbId);

        // embedding 模型或维度变更，触发全部对象重建索引
        if (needsReindex) {
            int itemCount = knowledgeItemRepository.countByKbId(kbId);
            if (itemCount > 0) {
                LOGGER.info("Index-affecting config changed for KB {}, triggering reindex of {} items", kbId, itemCount);
                List<KnowledgeItemEntity> items = knowledgeItemRepository.findByKnowledgeBaseId(kbId);
                for (KnowledgeItemEntity item : items) {
                    try {
                        knowledgeItemDomainService.reindex(item.getId());
                    } catch (Exception e) {
                        LOGGER.warn("Failed to trigger reindex for item {} in KB {}: {}",
                                item.getId(), kbId, e.getMessage());
                    }
                }
            }
        }
        return parseConfig(newExt);
    }

    /**
     * 查询知识库成员列表。
     *
     * @param kbId 知识库 ID
     * @return 成员列表
     */
    public List<KbMemberVO> listMembers(Long kbId) {
        if (!knowledgeBaseRepository.existsById(kbId)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Knowledge base not found");
        }
        List<KbMemberEntity> entities = knowledgeBaseRepository.findMembersByKbId(kbId);
        List<KbMemberVO> result = new ArrayList<>(entities.size());
        for (KbMemberEntity e : entities) {
            result.add(new KbMemberVO(e.getId(), e.getKbId(), e.getUserId(),
                e.getMemberRole() != null ? e.getMemberRole().getCode() : null, e.getStatus()));
        }
        return result;
    }

    /**
     * 添加知识库成员。
     *
     * @param kbId       知识库 ID
     * @param userId     用户 ID
     * @param memberRole 成员角色
     * @return 添加后的成员信息
     */
    public KbMemberVO addMember(Long kbId, Long userId, String memberRole) {
        requireKbManage(kbId);
        KbMemberEntity e = knowledgeBaseRepository.addMember(kbId, userId, memberRole);
        // 权限已扩大：递增该用户的权限版本，避免命中"变更前召回范围"的旧缓存。
        aclVersionService.bumpAcl(userId, kbId);
        LOGGER.info("【知识库】成员已添加 | kbId={} | userId={} | memberRole={}", kbId, userId, memberRole);
        return new KbMemberVO(e.getId(), e.getKbId(), e.getUserId(),
            e.getMemberRole() != null ? e.getMemberRole().getCode() : null, e.getStatus());
    }

    /**
     * 移除知识库成员。
     *
     * @param kbId   知识库 ID
     * @param userId 用户 ID
     */
    public void removeMember(Long kbId, Long userId) {
        requireKbManage(kbId);
        knowledgeBaseRepository.removeMember(kbId, userId);
        // 权限已回收：必须递增版本号，否则被回收用户仍能命中旧缓存内容（越权）。
        aclVersionService.bumpAcl(userId, kbId);
        LOGGER.info("【知识库】成员已移除 | kbId={} | userId={}", kbId, userId);
    }

    /**
     * 知识库管理权校验（改/删/成员管理共用），权限来源单一化。
     *
     * <p>唯一判定入口是团队角色 {@link TeamAuthorizationService#isAdminPlus(Long, Long)}：
     * <ul>
     *   <li>平台超管 —— 内部恒放行；</li>
     *   <li>团队 OWNER/ADMIN —— 可管理本团队所有知识库；</li>
     *   <li>库 owner 本人 —— 个人库落在个人团队，本人即该团队 OWNER，天然覆盖。</li>
     * </ul>
     * 不再引入团队级 kbPermissions 配置（那会让权限来源变成两套、与团队角色打架）。
     * 非团队成员一律 fail-closed。无登录身份的跨系统调用（currentUserId==null）保留旧行为，不拦截。</p>
     */
    private void requireKbManage(Long kbId) {
        KnowledgeBaseEntity kb = knowledgeBaseRepository.findById(kbId);
        if (kb == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Knowledge base not found");
        }
        Long currentUserId = unifiedIdentityProvider.getCurrentUserId();
        if (currentUserId == null) {
            return; // 跨系统调用无登录身份，保留旧行为
        }
        boolean ownerHimself = kb.getOwnerId() != null && kb.getOwnerId().equals(currentUserId);
        boolean teamAdmin = kb.getTeamId() != null
                && teamAuthorizationService.isAdminPlus(kb.getTeamId(), currentUserId);
        if (!ownerHimself && !teamAdmin) {
            throw new BizException(ErrorCodes.FORBIDDEN, "仅知识库拥有者或团队管理员可管理该知识库");
        }
    }

    /**
     * 创建知识库文件夹。
     *
     * @param kbCode   文件夹编码（全局唯一，必填）
     * @param name     文件夹名称
     * @param parentId 父文件夹 ID（null/0 表示根）
     * @return 创建的文件夹详情
     */
    public KnowledgeBaseDetailVO createFolder(String kbCode, String name, Long parentId) {
        if (kbCode == null || kbCode.isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "kbCode must not be blank");
        }
        if (knowledgeBaseRepository.existsByCode(kbCode)) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "Knowledge base code already exists: " + kbCode);
        }
        KnowledgeBaseEntity entity = new KnowledgeBaseEntity();
        entity.setKbCode(kbCode);
        entity.setKbName(name);
        entity.setKbType("folder");
        entity.setStatus("active");
        entity.setVisibilityScope("team");
        entity.setParentId(parentId != null && parentId != 0L ? parentId : null);
        Long currentUserId = unifiedIdentityProvider.getCurrentUserId();
        entity.setCreatedBy(currentUserId);
        KnowledgeBaseEntity saved = knowledgeBaseRepository.save(entity);
        LOGGER.info("【知识库】文件夹已创建 | kbId={} | kbCode={} | name={}", saved.getId(), kbCode, name);
        return toDetailVO(saved);
    }

    /**
     * 获取知识库的层级路径（面包屑）。
     */
    public List<KnowledgeBaseDetailVO> getPathChain(Long kbId) {
        if (kbId == null) {
            return new ArrayList<>();
        }
        List<KnowledgeBaseEntity> chain = knowledgeBaseRepository.findPathChain(kbId);
        List<KnowledgeBaseDetailVO> result = new ArrayList<>(chain.size());
        for (KnowledgeBaseEntity entity : chain) {
            result.add(toDetailVO(entity));
        }
        return result;
    }

    // ==================== Entity → VO ====================

    private KnowledgeBaseDetailVO toDetailVO(KnowledgeBaseEntity entity) {
        KnowledgeBaseDetailVO detail = new KnowledgeBaseDetailVO();
        detail.setId(entity.getId());
        detail.setKbCode(entity.getKbCode());
        detail.setKbName(entity.getKbName());
        detail.setKbType(entity.getKbType());
        detail.setTeamId(entity.getTeamId());
        detail.setVisibilityScope(entity.getVisibilityScope());
        detail.setOwnerId(entity.getOwnerId());
        detail.setDescription(entity.getDescription());
        detail.setStatus(entity.getStatus());
        detail.setParentId(entity.getParentId());
        detail.setSensitivityLevel(entity.getSensitivityLevel());
        if ("folder".equals(entity.getKbType())) {
            detail.setChildrenCount(knowledgeBaseRepository.countChildren(entity.getId()));
        }
        return detail;
    }

    private List<KnowledgeBaseDetailVO> toDetailVOList(List<KnowledgeBaseEntity> entities) {
        List<KnowledgeBaseDetailVO> result = new ArrayList<>(entities.size());
        for (KnowledgeBaseEntity e : entities) {
            result.add(toDetailVO(e));
        }
        return result;
    }

    private List<KnowledgeBaseSummaryVO> toSummaryVOList(List<KnowledgeBaseEntity> entities) {
        List<KnowledgeBaseSummaryVO> result = new ArrayList<>(entities.size());
        for (KnowledgeBaseEntity e : entities) {
            KnowledgeBaseSummaryVO vo = new KnowledgeBaseSummaryVO(e.getId(), e.getKbName(),
                e.getKbCode(), e.getKbType(), e.getStatus(), e.getUpdatedAt());
            vo.setParentId(e.getParentId());
            vo.setSensitivityLevel(e.getSensitivityLevel());
            if ("folder".equals(e.getKbType())) {
                vo.setChildrenCount(knowledgeBaseRepository.countChildren(e.getId()));
            }
            // 填充文档数和 FAQ 数，供仪表盘等页面使用
            vo.setItemCount(knowledgeItemRepository.countByKbId(e.getId()));
            vo.setFaqCount(faqRepository.countByKbId(e.getId()));
            result.add(vo);
        }
        return result;
    }

    // ==================== Config ====================

    private static KbConfigVO parseConfig(String extAttrs) {
        KbConfigVO config = new KbConfigVO();
        if (extAttrs == null || extAttrs.isEmpty() || "{}".equals(extAttrs)) {
            return config;
        }
        try {
            JSONObject json = JSONUtil.parseObj(extAttrs);
            config.setEmbeddingModel(json.getStr("embeddingModel"));
            config.setEmbeddingDimension(json.getInt("embeddingDimension"));
            config.setRerankerModel(json.getStr("rerankerModel"));
            config.setFileProcessingModel(json.getStr("fileProcessingModel"));
            config.setEnableSemanticChunk(json.getBool("enableSemanticChunk"));
            config.setEnableEmbeddedImageVlm(json.getBool("enableEmbeddedImageVlm"));
            config.setEmbeddedImageVlmMode(json.getStr("embeddedImageVlmMode"));
            config.setEmbeddedImageVlmMaxImages(json.getInt("embeddedImageVlmMaxImages"));
            config.setEnableImageEmbedding(json.getBool("enableImageEmbedding"));
            config.setAsrModel(json.getStr("asrModel"));
            config.setEnableAsr(json.getBool("enableAsr"));
            config.setLlmModel(json.getStr("llmModel"));
            config.setMultimodalModel(json.getStr("multimodalModel"));
            config.setMultimodalEmbeddingModel(json.getStr("multimodalEmbeddingModel"));
            config.setConfigVersion(json.getStr("configVersion"));
            // graphConfig: 从 extAttrs 中提取，存储为 JSON 字符串
            Object graphConfigObj = json.get("graphConfig");
            if (graphConfigObj != null) {
                config.setGraphConfig(graphConfigObj instanceof String
                    ? (String) graphConfigObj
                    : JSONUtil.toJsonStr(graphConfigObj));
            }
            // enableGraph: KB 级图谱开关，默认 false（未配置视为关闭）
            config.setEnableGraph(json.getBool("enableGraph", Boolean.FALSE));
            // faqPriorityThreshold: FAQ 直接回答阈值，默认 9.0，钳制到 [6, 10]
            Double faqThreshold = json.getDouble("faqPriorityThreshold");
            config.setFaqPriorityThreshold(clampFaqThreshold(faqThreshold));
            // LLM 思考模式页面开关：null 表示未配置（沿用场景默认值），非 null 时读回用户选择
            config.setLlmThinkingEnrichment(json.getBool("llmThinkingEnrichment"));
            config.setLlmThinkingQa(json.getBool("llmThinkingQa"));
            // metadataSchema: 自定义元数据 schema（JSON 数组），存储时保持字符串形态供前端解析
            Object metadataSchemaObj = json.get("metadataSchema");
            if (metadataSchemaObj != null) {
                config.setMetadataSchema(metadataSchemaObj instanceof String
                    ? (String) metadataSchemaObj
                    : JSONUtil.toJsonStr(metadataSchemaObj));
            }
            // chunk 问题生成：默认关闭；null 表示未配置（沿用默认 false）
            config.setEnableFaqGeneration(json.getBool("enableFaqGeneration"));
            Integer maxQ = json.getInt("faqMaxQuestions");
            config.setFaqMaxQuestions(maxQ == null ? null : Math.max(1, Math.min(5, maxQ)));
            // 多路融合策略：weighted/rrf，其他值忽略（沿用默认）
            String fs = json.getStr("fusionStrategy");
            config.setFusionStrategy(fs);
        } catch (Exception e) {
            LOGGER.warn("parseConfig failed, returning default config | extAttrs={}", extAttrs, e);
        }
        return config;
    }

    /** FAQ 直接回答阈值：null/越界 → 默认 9.0；否则钳制到 [6, 10]。 */
    private static double clampFaqThreshold(Double value) {
        if (value == null || Double.isNaN(value) || Double.isInfinite(value)) {
            return 9.0;
        }
        return Math.max(6.0, Math.min(10.0, value));
    }

    private static String configToJson(KbConfigVO config, String oldExtAttrs) {
        // 合并模式：在旧 extAttrs 基础上只更新 KbConfigVO 中的字段，
        // 保留 KbConfigVO 之外的字段（如 graphConfig、entityTypes 等）
        JSONObject json;
        if (oldExtAttrs != null && !oldExtAttrs.isEmpty() && !"{}".equals(oldExtAttrs)) {
            try {
                json = JSONUtil.parseObj(oldExtAttrs);
            } catch (Exception e) {
                LOGGER.warn("configToJson: failed to parse oldExtAttrs, using empty base | oldExtAttrs={}", oldExtAttrs, e);
                json = new JSONObject();
            }
        } else {
            json = new JSONObject();
        }
        if (config.getEmbeddingModel() != null) json.set("embeddingModel", config.getEmbeddingModel());
        if (config.getEmbeddingDimension() != null) json.set("embeddingDimension", config.getEmbeddingDimension());
        if (config.getRerankerModel() != null) json.set("rerankerModel", config.getRerankerModel());
        if (config.getFileProcessingModel() != null) json.set("fileProcessingModel", config.getFileProcessingModel());
        // 语义分块与内嵌图片增强开关：非 null 时写回（null 表示不修改）
        if (config.getEnableSemanticChunk() != null) {
            json.set("enableSemanticChunk", config.getEnableSemanticChunk());
        }
        if (config.getEnableEmbeddedImageVlm() != null) {
            json.set("enableEmbeddedImageVlm", config.getEnableEmbeddedImageVlm());
        }
        if (config.getEmbeddedImageVlmMode() != null) {
            String mode = config.getEmbeddedImageVlmMode().trim().toLowerCase();
            if ("describe".equals(mode) || "ocr".equals(mode)) {
                json.set("embeddedImageVlmMode", mode);
            }
        }
        if (config.getEmbeddedImageVlmMaxImages() != null) {
            json.set("embeddedImageVlmMaxImages", Math.max(0, Math.min(100, config.getEmbeddedImageVlmMaxImages())));
        }
        if (config.getEnableImageEmbedding() != null) {
            json.set("enableImageEmbedding", config.getEnableImageEmbedding());
        }
        if (config.getAsrModel() != null) json.set("asrModel", config.getAsrModel());
        if (config.getEnableAsr() != null) json.set("enableAsr", config.getEnableAsr());
        if (config.getLlmModel() != null) json.set("llmModel", config.getLlmModel());
        if (config.getMultimodalModel() != null) json.set("multimodalModel", config.getMultimodalModel());
        if (config.getMultimodalEmbeddingModel() != null) json.set("multimodalEmbeddingModel", config.getMultimodalEmbeddingModel());
        if (config.getConfigVersion() != null) json.set("configVersion", config.getConfigVersion());
        // enableGraph: 非 null 时写回（null 表示不修改）
        if (config.getEnableGraph() != null) json.set("enableGraph", config.getEnableGraph());
        // faqPriorityThreshold: 非 null 时写回，钳制到 [6, 10]
        if (config.getFaqPriorityThreshold() != null) {
            json.set("faqPriorityThreshold", clampFaqThreshold(config.getFaqPriorityThreshold()));
        }
        // LLM 思考模式页面开关：非 null 时写回（null 表示不修改）
        if (config.getLlmThinkingEnrichment() != null) {
            json.set("llmThinkingEnrichment", config.getLlmThinkingEnrichment());
        }
        if (config.getLlmThinkingQa() != null) {
            json.set("llmThinkingQa", config.getLlmThinkingQa());
        }
        // metadataSchema: 非 null 时写回（支持 null 表示不修改）；尝试解析为 JSON 数组存储，失败则按原字符串
        if (config.getMetadataSchema() != null) {
            String schema = config.getMetadataSchema();
            try {
                json.set("metadataSchema", JSONUtil.parseArray(schema));
            } catch (Exception e) {
                LOGGER.warn("configToJson: metadataSchema is not a JSON array, storing as string", e);
                json.set("metadataSchema", schema);
            }
        }
        // chunk 问题生成开关：非 null 时写回（null 表示不修改）
        if (config.getEnableFaqGeneration() != null) {
            json.set("enableFaqGeneration", config.getEnableFaqGeneration());
        }
        if (config.getFaqMaxQuestions() != null) {
            json.set("faqMaxQuestions", Math.max(1, Math.min(5, config.getFaqMaxQuestions())));
        }
        if (config.getFusionStrategy() != null) {
            String fs = config.getFusionStrategy().trim().toLowerCase();
            if ("rrf".equals(fs) || "weighted".equals(fs)) {
                json.set("fusionStrategy", fs);
            }
        }
        // graphConfig: 非 null 时写回 extAttrs（支持 null 表示不修改）
        if (config.getGraphConfig() != null) {
            // 尝试解析为 JSON 对象存储，保持 extAttrs 中 graphConfig 为对象格式
            try {
                json.set("graphConfig", JSONUtil.parseObj(config.getGraphConfig()));
            } catch (Exception e) {
                LOGGER.warn("configToJson: failed to parse graphConfig as JSON, storing as string", e);
                json.set("graphConfig", config.getGraphConfig());
            }
        }
        return json.toString();
    }

    /**
     * 检测配置变更是否需要触发索引重建。
     *
     * <p>重构后 KB 级配置仅包含模型参数。文档级参数（chunk 策略等）已下沉到上传时的预设模版。</p>
     * <p>需要重建索引的变更：</p>
     * <ul>
     *   <li>embeddingModel — 向量模型变了</li>
     *   <li>embeddingDimension — 维度变了</li>
     * </ul>
     * <p>不需要重建索引的变更（仅影响检索/排序）：</p>
     * <ul>
     *   <li>rerankerModel — 仅影响 rerank 结果</li>
     *   <li>fileProcessingModel / enableSemanticChunk — 仅影响后续导入的分块方式，不触发历史索引重建</li>
     *   <li>enableEmbeddedImageVlm / embeddedImageVlmMode / embeddedImageVlmMaxImages / enableImageEmbedding — 仅影响后续导入的图片增强与向量化，不触发历史索引重建</li>
     *   <li>asrModel / enableAsr — 仅影响后续导入的音频转写，不触发历史索引重建</li>
     * </ul>
     */
    private boolean detectReindexNeeded(KbConfigVO oldConfig, KbConfigVO newConfig) {
        if (changed(oldConfig.getEmbeddingModel(), newConfig.getEmbeddingModel())) {
            LOGGER.info("Config changed: embeddingModel {} -> {}", oldConfig.getEmbeddingModel(), newConfig.getEmbeddingModel());
            return true;
        }
        if (changed(oldConfig.getEmbeddingDimension(), newConfig.getEmbeddingDimension())) {
            LOGGER.info("Config changed: embeddingDimension {} -> {}", oldConfig.getEmbeddingDimension(), newConfig.getEmbeddingDimension());
            return true;
        }
        return false;
    }

    private static <T> boolean changed(T oldVal, T newVal) {
        if (newVal == null) return false;
        return !newVal.equals(oldVal);
    }

    /**
     * 根据知识库类型推导默认可见范围。
     *
     * <p>设计依据：{@code RAG知识库表结构详细设计.md} §6.4 visibility_scope</p>
     * <p>personal 类型默认私有，其余默认团队可见</p>
     */
    private static String deriveDefaultVisibility(String kbType) {
        if ("personal".equals(kbType)) {
            return "private";
        }
        return "team";
    }
}
