package com.airag.application.auth;

import cn.hutool.core.util.IdUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.infrastructure.entity.TeamEntity;
import com.airag.infrastructure.entity.TeamMemberEntity;
import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.repository.TeamRepository;
import com.airag.infrastructure.repository.UserRepository;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 用户自助注册用例。
 *
 * <p>开放注册：任何人均可注册，注册后自动创建一个独立个人团队，
 * 用户作为该团队 owner，teamId 绑定为其默认团队，角色为普通 user。
 * 密码 PBKDF2 哈希存储，明文不落库。</p>
 */
@Component
public class RegisterUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(RegisterUseCase.class);

    private final UserRepository userRepository;
    private final TeamRepository teamRepository;
    private final PasswordHasher passwordHasher;

    public RegisterUseCase(UserRepository userRepository,
                           TeamRepository teamRepository,
                           PasswordHasher passwordHasher) {
        this.userRepository = userRepository;
        this.teamRepository = teamRepository;
        this.passwordHasher = passwordHasher;
    }

    /** 注册请求参数。 */
    public static class Command {
        private String username;
        private String displayName;
        private String password;
        private String email;

        public String getUsername() { return username; }
        public void setUsername(String username) { this.username = username; }
        public String getDisplayName() { return displayName; }
        public void setDisplayName(String displayName) { this.displayName = displayName; }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }
    }

    /**
     * 执行注册：创建用户 + 个人团队，返回新用户实体。
     * 登录会话由 controller 层负责建立。
     */
    public UserEntity register(Command command) {
        String username = command.getUsername() == null ? null : command.getUsername().trim();
        String password = command.getPassword();
        String email = command.getEmail() == null ? null : command.getEmail().trim();
        validate(username, password, email);

        // 对外身份唯一校验：用户名、user_code 与邮箱三方都不能撞车。
        Long dup = userRepository.selectCount(new LambdaQueryWrapper<UserEntity>()
                .eq(UserEntity::getUserName, username)
                .or().eq(UserEntity::getUserCode, username)
                .or().eq(UserEntity::getEmail, email));
        if (dup != null && dup > 0) {
            throw new BizException(ErrorCodes.CONFLICT, "用户名或邮箱已存在");
        }

        // 创建用户
        UserEntity user = new UserEntity();
        user.setUserName(username);
        user.setUserCode(username);
        String displayName = command.getDisplayName() == null || command.getDisplayName().isBlank()
                ? username : command.getDisplayName().trim();
        user.setDisplayName(displayName);
        user.setEmail(email);
        user.setPasswordHash(passwordHasher.hash(password));
        user.setStatus("active");

        // 先插入用户拿到 ID，再建个人团队并回填 teamId
        userRepository.insert(user);

        TeamEntity team = new TeamEntity();
        team.setTeamCode("personal-" + IdUtil.getSnowflakeNextIdStr());
        team.setTeamName(displayName + "的个人空间");
        team.setDescription("注册时自动创建的个人团队");
        team.setOwnerId(user.getId());
        team.setStatus("active");
        TeamEntity savedTeam = teamRepository.insert(team);

        TeamMemberEntity owner = new TeamMemberEntity();
        owner.setTeamId(savedTeam.getId());
        owner.setUserId(user.getId());
        owner.setMemberRole("owner");
        owner.setStatus("active");
        teamRepository.join(owner);

        user.setTeamId(savedTeam.getId());
        userRepository.updateById(user);

        LOGGER.info("【注册】用户注册成功 | userId={} | username={} | teamId={}",
                user.getId(), username, savedTeam.getId());

        return user;
    }

    private void validate(String username, String password, String email) {
        if (username == null || username.isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "用户名不能为空");
        }
        if (email == null || email.isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "邮箱不能为空");
        }
        if (!email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "邮箱格式不正确");
        }
        if (username.length() < 3 || username.length() > 64) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "用户名长度需在 3-64 之间");
        }
        if (!username.matches("[A-Za-z0-9_.-]+")) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "用户名仅允许字母、数字、下划线、点、短横线");
        }
        if (password == null || password.length() < 6) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "密码长度不能少于 6 位");
        }
    }
}
