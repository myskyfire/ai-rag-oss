package com.airag.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.airag.common.auth.TeamMembershipVO;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.application.auth.PasswordHasher;
import com.airag.application.auth.RegisterUseCase;
import com.airag.controller.request.LoginRequest;
import com.airag.framework.auth.config.AuthProperties;
import com.airag.framework.auth.model.SimpleLoginUser;
import com.airag.infrastructure.entity.TeamEntity;
import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.repository.TeamRepository;
import com.airag.infrastructure.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.airag.common.constant.ErrorCodes.UNAUTHORIZED;

/**
 * 认证控制器。
 *
 * <p>提供本地账号登录能力：
 * <ul>
 *   <li><b>账号登录</b>：POST /rag/auth/login，先匹配配置 admin，再查数据库用户（用户名或邮箱）</li>
 * </ul>
 *
 * <p>跨系统调用由 CrossSystemAuthInterceptor 处理，不经过此控制器。
 *
 * @since 2026-07-01
 */
@RestController
@RequestMapping("/rag/auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final AuthProperties authProperties;
    private final UserRepository userRepository;
    private final TeamRepository teamRepository;
    private final PasswordHasher passwordHasher;
    private final RegisterUseCase registerUseCase;

    public AuthController(AuthProperties authProperties,
                          UserRepository userRepository,
                          TeamRepository teamRepository,
                          PasswordHasher passwordHasher,
                          RegisterUseCase registerUseCase) {
        this.authProperties = authProperties;
        this.userRepository = userRepository;
        this.teamRepository = teamRepository;
        this.passwordHasher = passwordHasher;
        this.registerUseCase = registerUseCase;
    }

    /**
     * Admin 用户名密码登录。
     *
     * <p>仅支持配置 {@code rag.auth.admin.*} 中指定的管理员账号。
     * 调用 {@code StpUtil.login()} 后 Sa-Token 自动将 token 写入 Cookie（Cookie 名为 Authorization）。
     *
     * @param request 登录请求（username / password）
     * @return 不含密码的用户信息
     */
    @PostMapping("/login")
    public ApiResponse<SimpleLoginUser> login(@RequestBody LoginRequest request) {
        log.info("登录请求: username={}", request.getUsername());

        // 1. 优先匹配配置 admin（长期保留，不走数据库）
        SimpleLoginUser admin = authProperties.getAdmin();
        if (admin.getUsername() != null && admin.getPassword() != null
                && admin.getUsername().equals(request.getUsername())
                && admin.getPassword().equals(request.getPassword())) {
            // 配置 admin 天然具备平台超管身份（独立于数据库团队 RBAC）
            admin.setPlatformAdmin(true);
            // 平台超管同时保留团队 owner 视角，供前端「平台 / 团队」切换使用
            admin.setTeamRole(resolveTeamRoleOrDefault(admin.getTeamId(), admin.getUserId(), "owner"));
            admin.setMemberships(buildMemberships(admin.getTeamId(), admin.getUserId(), "owner"));
            SimpleLoginUser adminCopy = admin.safeCopy();
            StpUtil.login(admin.getUserId());
            StpUtil.getSession().set("user", adminCopy);
            log.info("Admin 登录成功: userId={}, username={}", admin.getUserId(), admin.getUsername());
            return ApiResponse.success(adminCopy, TraceIdHolder.getOrCreate());
        }

        // 2. 数据库注册用户：优先按登录名，其次按邮箱（对外唯一身份锚点）查找 + 校验 PBKDF2 密码
        UserEntity user = userRepository.findByUserName(request.getUsername());
        if (user == null) {
            user = userRepository.findByEmail(request.getUsername());
        }
        if (user == null || !"active".equals(user.getStatus())
                || !passwordHasher.verify(request.getPassword(), user.getPasswordHash())) {
            throw new BizException(UNAUTHORIZED, "用户名或密码错误");
        }

        SimpleLoginUser loginUser = new SimpleLoginUser();
        loginUser.setUserId(String.valueOf(user.getId()));
        loginUser.setUsername(user.getUserName());
        loginUser.setDisplayName(user.getDisplayName());
        loginUser.setRole("user");
        loginUser.setTeamId(user.getTeamId());
        // 平台超管标记来自数据库独立字段，与团队角色无关
        loginUser.setPlatformAdmin(user.getIsPlatformAdmin() != null && user.getIsPlatformAdmin() == 1);
        // 团队角色来自 sys_team_member.member_role（按默认团队），前端据此做菜单分流
        loginUser.setTeamRole(resolveTeamRoleOrDefault(user.getTeamId(), String.valueOf(user.getId()), "member"));
        loginUser.setMemberships(loadMemberships(loginUser));
        StpUtil.login(user.getId());
        StpUtil.getSession().set("user", loginUser);
        log.info("用户 登录成功: userId={}, username={}, teamId={}",
                user.getId(), user.getUserName(), user.getTeamId());
        return ApiResponse.success(loginUser, TraceIdHolder.getOrCreate());
    }

    /**
     * 用户自助注册。
     *
     * <p>开放注册，注册后自动创建个人团队并直接登录。
     *
     * @param request 注册请求（username / password / displayName / email）
     * @return 不含密码的用户信息
     */
    @PostMapping("/register")
    public ApiResponse<SimpleLoginUser> register(@RequestBody RegisterRequest request) {
        RegisterUseCase.Command command = new RegisterUseCase.Command();
        command.setUsername(request.getUsername());
        command.setPassword(request.getPassword());
        command.setDisplayName(request.getDisplayName());
        command.setEmail(request.getEmail());
        UserEntity created = registerUseCase.register(command);

        // 注册后直接登录：角色=user，teamId=自动创建的个人团队
        SimpleLoginUser loginUser = new SimpleLoginUser();
        loginUser.setUserId(String.valueOf(created.getId()));
        loginUser.setUsername(created.getUserName());
        loginUser.setDisplayName(created.getDisplayName());
        loginUser.setRole("user");
        loginUser.setTeamId(created.getTeamId());
        loginUser.setTeamRole("owner"); // 注册即个人团队 owner
        loginUser.setMemberships(loadMemberships(loginUser));
        StpUtil.login(created.getId());
        StpUtil.getSession().set("user", loginUser);
        log.info("用户注册并登录成功: userId={}, username={}, teamId={}",
                created.getId(), created.getUserName(), created.getTeamId());
        return ApiResponse.success(loginUser, TraceIdHolder.getOrCreate());
    }

    /** 注册请求体。 */
    public static class RegisterRequest {
        private String username;
        private String password;
        private String displayName;
        private String email;

        public String getUsername() { return username; }
        public void setUsername(String username) { this.username = username; }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
        public String getDisplayName() { return displayName; }
        public void setDisplayName(String displayName) { this.displayName = displayName; }
        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }
    }

    /**
     * 获取当前登录用户信息。
     *
     * @return 不含密码的用户信息
     */
    @GetMapping("/userinfo")
    public ApiResponse<SimpleLoginUser> userinfo() {
        // Controller 阶段可安全使用 StpUtil（SaInterceptor 已初始化上下文）
        if (!StpUtil.isLogin()) {
            throw new BizException(UNAUTHORIZED, "未登录或会话已过期");
        }
        SimpleLoginUser user = (SimpleLoginUser) StpUtil.getSession().get("user");
        if (user == null) {
            throw new BizException(ErrorCodes.SYSTEM_ERROR, "用户会话数据缺失");
        }
        // 角色可能在会话期间被团队管理员调整，userinfo 重新解析并回写会话，前端无需重新登录
        String freshRole = resolveTeamRoleOrDefault(user.getTeamId(), user.getUserId(), null);
        boolean changed = false;
        if (freshRole != null && !freshRole.equals(user.getTeamRole())) {
            user.setTeamRole(freshRole);
            changed = true;
        }
        // 成员列表也实时刷新（可能新加入了其它团队）
        user.setMemberships(loadMemberships(user));
        if (changed) {
            StpUtil.getSession().set("user", user);
        }
        return ApiResponse.success(user, TraceIdHolder.getOrCreate());
    }

    /**
     * 组装 memberships（展示层 VO 在此形成，DAO 只返回实体）。
     *
     * <p>配置 admin（userId=0）不在成员表，按当前团队构造单条 owner；
     * 数据库用户以 listByUser 拿活跃团队实体，再逐团队用 resolveTeamRole 取角色。</p>
     */
    private java.util.List<TeamMembershipVO> loadMemberships(SimpleLoginUser user) {
        try {
            Long uid = Long.valueOf(user.getUserId());
            if (uid == 0L) { // 配置 admin 不在 sys_team_member 中
                return buildMemberships(user.getTeamId(), user.getUserId(), "owner");
            }
            java.util.List<TeamEntity> teams = teamRepository.listByUser(uid);
            java.util.List<TeamMembershipVO> list = new java.util.ArrayList<>();
            for (TeamEntity team : teams) {
                String role = teamRepository.resolveTeamRole(team.getId(), uid);
                list.add(new TeamMembershipVO(team.getId(), team.getTeamName(),
                        team.getTeamCode(), role != null ? role : "member"));
            }
            return list.isEmpty()
                    ? buildMemberships(user.getTeamId(), user.getUserId(), user.getTeamRole())
                    : list;
        } catch (NumberFormatException e) {
            return buildMemberships(user.getTeamId(), user.getUserId(), user.getTeamRole());
        }
    }

    /** 为不在成员表的账号（配置 admin 等）构造单条 memberships。 */
    private java.util.List<TeamMembershipVO> buildMemberships(Long teamId, String userId, String role) {
        java.util.List<TeamMembershipVO> list = new java.util.ArrayList<>();
        if (teamId != null) {
            TeamEntity team = teamRepository.findById(teamId);
            String name = team != null ? team.getTeamName() : "默认工作空间";
            String code = team != null ? team.getTeamCode() : null;
            list.add(new TeamMembershipVO(teamId, name, code, role != null ? role : "member"));
        }
        return list;
    }

    /** 解析团队角色，失败或缺失时回退默认值；配置 admin（userId=0）不在 sys_user 中，按 owner 兜底。 */
    private String resolveTeamRoleOrDefault(Long teamId, String userId, String defaultValue) {
        if (teamId == null || userId == null) {
            return defaultValue;
        }
        try {
            String role = teamRepository.resolveTeamRole(teamId, Long.valueOf(userId));
            return role != null ? role : defaultValue;
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * 切换工作空间（团队）。
     *
     * <p>参照 WeKnora 的「切换租户」语义：校验目标团队是当前用户的活跃成员后，
     * 改写会话中的 teamId / teamRole。后端所有业务接口统一经 PermissionHelper
     * 读取会话 teamId 做数据隔离，因此切换后各接口的数据边界自动跟随，
     * 无需逐个接口改造。前端切换成功后应回到目标团队门户重新加载数据。</p>
     *
     * @param request 目标 teamId
     * @return 更新后的用户信息（teamId / teamRole / memberships 均为新工作空间）
     */
    @PostMapping("/switch-team")
    public ApiResponse<SimpleLoginUser> switchTeam(@RequestBody SwitchTeamRequest request) {
        if (!StpUtil.isLogin()) {
            throw new BizException(UNAUTHORIZED, "未登录或会话已过期");
        }
        SimpleLoginUser user = (SimpleLoginUser) StpUtil.getSession().get("user");
        if (user == null) {
            throw new BizException(ErrorCodes.SYSTEM_ERROR, "用户会话数据缺失");
        }
        Long targetTeamId = request == null ? null : request.getTeamId();
        if (targetTeamId == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "目标工作空间不能为空");
        }

        // 目标团队必须存在且启用
        TeamEntity team = teamRepository.findById(targetTeamId);
        if (team == null || !"active".equals(team.getStatus())) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "目标工作空间不存在或已停用");
        }

        // 必须是活跃成员，或团队 owner（兼容配置 admin 等不在成员表的账号）
        Long userId = parseUserId(user.getUserId());
        boolean member = userId != null && teamRepository.isActiveMember(targetTeamId, userId);
        boolean owner = userId != null && userId.equals(team.getOwnerId());
        boolean platformAdminUser = user.isPlatformAdmin() || ROLE_ADMIN.equals(user.getRole());
        if (!member && !owner && !platformAdminUser) {
            throw new BizException(ErrorCodes.FORBIDDEN, "你不是该工作空间的成员，无法切换");
        }

        // 解析目标团队角色并改写会话上下文
        String role = teamRepository.resolveTeamRole(targetTeamId, userId);
        if (role == null) {
            role = Boolean.TRUE.equals(owner) ? "owner" : "member";
        }
        user.setTeamId(targetTeamId);
        user.setTeamRole(role);
        user.setMemberships(loadMemberships(user));
        StpUtil.getSession().set("user", user);
        log.info("切换工作空间成功: userId={}, teamId={}, role={}", user.getUserId(), targetTeamId, role);
        return ApiResponse.success(user, TraceIdHolder.getOrCreate());
    }

    private static final String ROLE_ADMIN = "admin";

    private Long parseUserId(String userId) {
        try {
            return userId == null ? null : Long.valueOf(userId);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 切换工作空间请求体。 */
    public static class SwitchTeamRequest {
        private Long teamId;
        public Long getTeamId() { return teamId; }
        public void setTeamId(Long teamId) { this.teamId = teamId; }
    }

    /**
     * 查询个人资料完整视图（含邮箱）。
     *
     * <p>登录态 SimpleLoginUser 不含 email，个人资料页单独取。配置 admin 不在 sys_user，
     * 用会话里的 displayName/username 兜底，email 返回空。</p>
     */
    @GetMapping("/profile")
    public ApiResponse<java.util.Map<String, Object>> getProfile() {
        if (!StpUtil.isLogin()) {
            throw new BizException(UNAUTHORIZED, "未登录或会话已过期");
        }
        SimpleLoginUser user = (SimpleLoginUser) StpUtil.getSession().get("user");
        if (user == null) {
            throw new BizException(ErrorCodes.SYSTEM_ERROR, "用户会话数据缺失");
        }
        java.util.Map<String, Object> view = new java.util.LinkedHashMap<>();
        view.put("userId", user.getUserId());
        view.put("username", user.getUsername());
        view.put("displayName", user.getDisplayName());
        view.put("role", user.getRole());
        view.put("platformAdmin", user.isPlatformAdmin());
        // 数据库用户从 sys_user 补全邮箱；配置 admin 走空值兜底
        String email = "";
        Long uid = parseUserId(user.getUserId());
        if (uid != null && uid != 0L) {
            UserEntity entity = userRepository.findById(uid);
            if (entity != null && entity.getEmail() != null) {
                email = entity.getEmail();
            }
        }
        view.put("email", email);
        view.put("editable", uid != null && uid != 0L);
        return ApiResponse.success(view, TraceIdHolder.getOrCreate());
    }

    /**
     * 更新个人资料（显示名、邮箱）。
     *
     * <p>仅数据库用户可修改（配置 admin 不在 sys_user 表，提示不支持在线改资料）。
     * 邮箱唯一，需查重；更新后回写 session 里的 user，前端无需重新登录。</p>
     */
    @org.springframework.web.bind.annotation.PutMapping("/profile")
    public ApiResponse<SimpleLoginUser> updateProfile(
            @RequestBody com.airag.controller.request.UpdateProfileRequest request) {
        if (!StpUtil.isLogin()) {
            throw new BizException(UNAUTHORIZED, "未登录或会话已过期");
        }
        SimpleLoginUser user = (SimpleLoginUser) StpUtil.getSession().get("user");
        if (user == null) {
            throw new BizException(ErrorCodes.SYSTEM_ERROR, "用户会话数据缺失");
        }
        Long uid = parseUserId(user.getUserId());
        if (uid == null || uid == 0L) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "配置管理员资料由系统配置管理，不支持在线修改");
        }
        UserEntity entity = userRepository.findById(uid);
        if (entity == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "用户不存在");
        }
        if (request == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "请求参数为空");
        }
        String displayName = request.getDisplayName() == null ? null : request.getDisplayName().trim();
        String email = request.getEmail() == null ? null : request.getEmail().trim();
        if (displayName != null && !displayName.isEmpty()) {
            if (displayName.length() > 32) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "显示名称不能超过 32 个字符");
            }
            entity.setDisplayName(displayName);
        }
        if (email != null && !email.isEmpty()) {
            if (email.length() > 128 || !email.contains("@")) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "邮箱格式不正确");
            }
            UserEntity other = userRepository.findByEmail(email);
            if (other != null && !other.getId().equals(uid)) {
                throw new BizException(ErrorCodes.CONFLICT, "该邮箱已被使用");
            }
            entity.setEmail(email);
        }
        userRepository.updateById(entity);
        // 回写会话：登录态里的 displayName 也同步更新
        user.setDisplayName(entity.getDisplayName());
        StpUtil.getSession().set("user", user);
        log.info("个人资料更新成功: userId={}", uid);
        return ApiResponse.success(user.safeCopy(), TraceIdHolder.getOrCreate());
    }

    /**
     * 修改密码（需校验原密码）。
     *
     * <p>仅数据库用户可用；配置 admin 密码在系统配置中，提示不支持在线修改。
     * 新密码长度 8-64。密码以 PBKDF2 哈希落库，明文不落库。</p>
     */
    @PostMapping("/change-password")
    public ApiResponse<String> changePassword(
            @RequestBody com.airag.controller.request.ChangePasswordRequest request) {
        if (!StpUtil.isLogin()) {
            throw new BizException(UNAUTHORIZED, "未登录或会话已过期");
        }
        SimpleLoginUser user = (SimpleLoginUser) StpUtil.getSession().get("user");
        if (user == null) {
            throw new BizException(ErrorCodes.SYSTEM_ERROR, "用户会话数据缺失");
        }
        Long uid = parseUserId(user.getUserId());
        if (uid == null || uid == 0L) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "配置管理员密码由系统配置管理，不支持在线修改");
        }
        if (request == null || request.getOldPassword() == null || request.getNewPassword() == null) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "原密码与新密码不能为空");
        }
        UserEntity entity = userRepository.findById(uid);
        if (entity == null) {
            throw new BizException(ErrorCodes.RESOURCE_NOT_FOUND, "用户不存在");
        }
        if (!passwordHasher.verify(request.getOldPassword(), entity.getPasswordHash())) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "原密码不正确");
        }
        String newPwd = request.getNewPassword();
        if (newPwd.length() < 8 || newPwd.length() > 64) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "新密码长度需在 8-64 位之间");
        }
        if (newPwd.equals(request.getOldPassword())) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "新密码不能与原密码相同");
        }
        entity.setPasswordHash(passwordHasher.hash(newPwd));
        userRepository.updateById(entity);
        log.info("密码修改成功: userId={}", uid);
        return ApiResponse.success("ok", TraceIdHolder.getOrCreate());
    }

    /**
     * 退出登录。
     *
     * @return 成功标记
     */
    @PostMapping("/logout")
    public ApiResponse<String> logout() {
        StpUtil.logout();
        return ApiResponse.success("ok", TraceIdHolder.getOrCreate());
    }
}
