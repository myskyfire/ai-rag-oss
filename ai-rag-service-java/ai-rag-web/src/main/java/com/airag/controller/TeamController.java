package com.airag.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import com.airag.application.storage.TeamStorageBackendService;
import com.airag.application.team.TeamUseCase;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import java.util.Map;
import com.airag.domain.team.dto.CreateTeamCommand;
import com.airag.domain.team.dto.CreateTeamInviteCommand;
import com.airag.domain.team.dto.JoinTeamByInviteCommand;
import com.airag.domain.team.dto.TransferOwnerCommand;
import com.airag.domain.team.dto.UpdateMemberRoleCommand;
import com.airag.domain.team.vo.TeamInviteVO;
import com.airag.domain.team.vo.TeamMemberVO;
import com.airag.domain.team.vo.TeamVO;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;

/**
 * 团队管理接口。
 *
 * <p>团队是用户自建的空间（项目组/兴趣组等），与组织架构解耦。
 * 用户可创建团队、加入多个团队；团队不对非成员公开，加入须凭成员生成的邀请码。</p>
 */
@RestController
@RequestMapping("/rag/teams")
public class TeamController {

    private static final Logger LOGGER = LoggerFactory.getLogger(TeamController.class);

    private final TeamUseCase teamUseCase;
    private final TeamStorageBackendService teamStorageBackendService;

    public TeamController(TeamUseCase teamUseCase, TeamStorageBackendService teamStorageBackendService) {
        this.teamUseCase = teamUseCase;
        this.teamStorageBackendService = teamStorageBackendService;
    }

    /** 创建团队（创建者自动成为 owner）。 */
    @PostMapping
    @SaCheckLogin
    public ApiResponse<TeamVO> create(@RequestBody CreateTeamCommand command) {
        LOGGER.info("【团队】创建团队 | teamName={}", command.getTeamName());
        return ApiResponse.success(teamUseCase.create(command), TraceIdHolder.getOrCreate());
    }

    /** 凭邀请码加入团队（唯一加入入口）。 */
    @PostMapping("/join-by-invite")
    @SaCheckLogin
    public ApiResponse<TeamVO> joinByInvite(@RequestBody JoinTeamByInviteCommand command) {
        return ApiResponse.success(teamUseCase.joinByInvite(command), TraceIdHolder.getOrCreate());
    }

    /** 退出团队（owner 不可退出）。 */
    @PostMapping("/{teamId}/leave")
    @SaCheckLogin
    public ApiResponse<Void> leave(@PathVariable("teamId") Long teamId) {
        LOGGER.info("【团队】退出团队 | teamId={}", teamId);
        teamUseCase.leave(teamId);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 我加入的团队（创建知识库时的团队选择器数据源）。 */
    @GetMapping("/mine")
    @SaCheckLogin
    public ApiResponse<List<TeamVO>> listMyTeams() {
        return ApiResponse.success(teamUseCase.listMyTeams(), TraceIdHolder.getOrCreate());
    }

    /** 团队详情（仅成员可见）。 */
    @GetMapping("/{teamId}")
    @SaCheckLogin
    public ApiResponse<TeamVO> get(@PathVariable("teamId") Long teamId) {
        return ApiResponse.success(teamUseCase.get(teamId), TraceIdHolder.getOrCreate());
    }

    /** 团队成员（仅成员可见）。 */
    @GetMapping("/{teamId}/members")
    @SaCheckLogin
    public ApiResponse<List<TeamMemberVO>> listMembers(@PathVariable("teamId") Long teamId) {
        return ApiResponse.success(teamUseCase.listMembers(teamId), TraceIdHolder.getOrCreate());
    }

    /** 生成邀请码（仅团队成员）。 */
    @PostMapping("/{teamId}/invites")
    @SaCheckLogin
    public ApiResponse<TeamInviteVO> createInvite(@PathVariable("teamId") Long teamId,
                                                  @RequestBody(required = false) CreateTeamInviteCommand command) {
        return ApiResponse.success(teamUseCase.createInvite(teamId, command == null ? new CreateTeamInviteCommand() : command),
                TraceIdHolder.getOrCreate());
    }

    /** 团队邀请码列表（仅成员可见）。 */
    @GetMapping("/{teamId}/invites")
    @SaCheckLogin
    public ApiResponse<List<TeamInviteVO>> listInvites(@PathVariable("teamId") Long teamId) {
        return ApiResponse.success(teamUseCase.listInvites(teamId), TraceIdHolder.getOrCreate());
    }

    /** 停用邀请码（仅发起人或团队创建者）。 */
    @PostMapping("/{teamId}/invites/{inviteId}/disable")
    @SaCheckLogin
    public ApiResponse<Void> disableInvite(@PathVariable("teamId") Long teamId,
                                           @PathVariable("inviteId") Long inviteId) {
        teamUseCase.disableInvite(teamId, inviteId);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    // ==================== 角色管理（V1.4 四档） ====================

    /** 修改成员角色（ADMIN+，受防提权约束）。 */
    @PutMapping("/{teamId}/members/{userId}/role")
    @SaCheckLogin
    public ApiResponse<Void> updateMemberRole(@PathVariable("teamId") Long teamId,
                                              @PathVariable("userId") Long userId,
                                              @RequestBody UpdateMemberRoleCommand command) {
        teamUseCase.updateMemberRole(teamId, userId, command);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 移除成员（ADMIN+，不能移除 OWNER）。 */
    @DeleteMapping("/{teamId}/members/{userId}")
    @SaCheckLogin
    public ApiResponse<Void> removeMember(@PathVariable("teamId") Long teamId,
                                          @PathVariable("userId") Long userId) {
        teamUseCase.removeMember(teamId, userId);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 任命 ADMIN（仅 OWNER）。 */
    @PostMapping("/{teamId}/admins/{userId}")
    @SaCheckLogin
    public ApiResponse<Void> appointAdmin(@PathVariable("teamId") Long teamId,
                                          @PathVariable("userId") Long userId) {
        teamUseCase.appointAdmin(teamId, userId);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 撤销 ADMIN（仅 OWNER）。 */
    @DeleteMapping("/{teamId}/admins/{userId}")
    @SaCheckLogin
    public ApiResponse<Void> revokeAdmin(@PathVariable("teamId") Long teamId,
                                         @PathVariable("userId") Long userId) {
        teamUseCase.revokeAdmin(teamId, userId);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 转让所有权（仅 OWNER，需 confirm=true）。 */
    @PostMapping("/{teamId}/transfer")
    @SaCheckLogin
    public ApiResponse<Void> transferOwner(@PathVariable("teamId") Long teamId,
                                           @RequestBody TransferOwnerCommand command) {
        teamUseCase.transferOwner(teamId, command);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 查团队审批开关（默认开）。 */
    @GetMapping("/{teamId}/settings/review")
    @SaCheckLogin
    public ApiResponse<Boolean> getReviewRequired(@PathVariable("teamId") Long teamId) {
        return ApiResponse.success(teamUseCase.isReviewRequired(teamId), TraceIdHolder.getOrCreate());
    }

    /** 设置团队审批开关（仅 ADMIN+）。 */
    @PutMapping("/{teamId}/settings/review")
    @SaCheckLogin
    public ApiResponse<Void> setReviewRequired(@PathVariable("teamId") Long teamId,
                                               @RequestParam("required") boolean required) {
        teamUseCase.setReviewRequired(teamId, required);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    // ── 团队级 S3 存储后端（借鉴 WeKnora storage_backends，收敛到 S3 兼容 + 团队粒度）──

    /** 查团队存储后端配置（脱敏，仅团队 ADMIN+）。 */
    @GetMapping("/{teamId}/settings/storage-backend")
    @SaCheckLogin
    public ApiResponse<Map<String, Object>> getStorageBackend(@PathVariable("teamId") Long teamId) {
        return ApiResponse.success(teamStorageBackendService.get(teamId), TraceIdHolder.getOrCreate());
    }

    /** 保存团队存储后端配置（仅团队 ADMIN+）。 */
    @PutMapping("/{teamId}/settings/storage-backend")
    @SaCheckLogin
    public ApiResponse<Map<String, Object>> saveStorageBackend(@PathVariable("teamId") Long teamId,
                                                               @RequestBody Map<String, Object> body) {
        LOGGER.info("【团队存储后端】保存配置 | teamId={}", teamId);
        return ApiResponse.success(teamStorageBackendService.save(teamId, body), TraceIdHolder.getOrCreate());
    }

    /** 删除团队存储后端配置，回落默认后端（仅团队 ADMIN+）。 */
    @DeleteMapping("/{teamId}/settings/storage-backend")
    @SaCheckLogin
    public ApiResponse<Void> deleteStorageBackend(@PathVariable("teamId") Long teamId) {
        LOGGER.info("【团队存储后端】删除配置 | teamId={}", teamId);
        teamStorageBackendService.delete(teamId);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }

    /** 测试 S3 连接（不落库）。AK/SK 可传脱敏占位，服务端会用已存凭据替换。 */
    @PostMapping("/{teamId}/settings/storage-backend/test")
    @SaCheckLogin
    public ApiResponse<Void> testStorageBackend(@PathVariable("teamId") Long teamId,
                                                @RequestBody Map<String, Object> body) {
        String endpoint = body.get("endpoint") == null ? null : String.valueOf(body.get("endpoint"));
        String ak = body.get("accessKey") == null ? null : String.valueOf(body.get("accessKey"));
        String sk = body.get("secretKey") == null ? null : String.valueOf(body.get("secretKey"));
        String region = body.get("region") == null ? null : String.valueOf(body.get("region"));
        teamStorageBackendService.testConnection(teamId, endpoint, ak, sk, region);
        return ApiResponse.success(null, TraceIdHolder.getOrCreate());
    }
}
