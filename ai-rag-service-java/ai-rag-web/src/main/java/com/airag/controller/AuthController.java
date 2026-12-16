package com.airag.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.common.response.ApiResponse;
import com.airag.common.trace.TraceIdHolder;
import com.airag.application.auth.PasswordHasher;
import com.airag.application.auth.RegisterUseCase;
import com.airag.controller.request.LoginRequest;
import com.airag.framework.auth.config.AuthProperties;
import com.airag.framework.auth.model.SimpleLoginUser;
import com.airag.infrastructure.entity.UserEntity;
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
    private final PasswordHasher passwordHasher;
    private final RegisterUseCase registerUseCase;

    public AuthController(AuthProperties authProperties,
                          UserRepository userRepository,
                          PasswordHasher passwordHasher,
                          RegisterUseCase registerUseCase) {
        this.authProperties = authProperties;
        this.userRepository = userRepository;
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
        return ApiResponse.success(user, TraceIdHolder.getOrCreate());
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
