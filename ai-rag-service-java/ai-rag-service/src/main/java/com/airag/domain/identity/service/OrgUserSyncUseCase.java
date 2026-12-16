package com.airag.domain.identity.service;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import com.airag.domain.identity.dto.OrgUserSyncCommand;
import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * A2/A4：组织用户同步（幂等 upsert）。
 *
 * <p>对接现有 SSO/HR 的用户属性同步，按 user_code（工号）幂等写入 sys_user：
 * 工号落 user_code，部门/职级/来源落 ext_attrs（不新建列、不自建 HR）。
 * 已存在用户只更新外部属性，<b>不覆盖本地密码与账号状态</b>，避免外部同步
 * 意外启用/提权本地账号。不做完整 SCIM 协议。同步入口是内部端点，由 SSO
 * 回调或定时任务驱动（本期只提供幂等写入能力，不内置具体 IdP 客户端）。</p>
 */
@Component
public class OrgUserSyncUseCase {

    private static final Logger LOGGER = LoggerFactory.getLogger(OrgUserSyncUseCase.class);

    private final UserRepository userRepository;

    public OrgUserSyncUseCase(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    /** 同步结果。 */
    public record SyncResult(Long userId, boolean created) {
    }

    public SyncResult sync(OrgUserSyncCommand cmd) {
        if (cmd == null || cmd.getUserCode() == null || cmd.getUserCode().isBlank()) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "userCode is required");
        }
        String userCode = cmd.getUserCode().trim();
        String userName = isBlank(cmd.getUserName()) ? userCode : cmd.getUserName().trim();
        String displayName = isBlank(cmd.getDisplayName()) ? userName : cmd.getDisplayName().trim();

        UserEntity existing = userRepository.findByUserCode(userCode);
        if (existing != null) {
            // 幂等更新：只写外部属性字段，保留 password_hash / status / is_platform_admin
            existing.setUserName(userName);
            existing.setDisplayName(displayName);
            existing.setEmail(trimToNull(cmd.getEmail()));
            existing.setMobile(trimToNull(cmd.getMobile()));
            existing.setExtAttrs(mergeExtAttrs(existing.getExtAttrs(), cmd));
            userRepository.updateById(existing);
            LOGGER.info("【组织同步】更新外部用户 | userId={} | userCode={}", existing.getId(), userCode);
            return new SyncResult(existing.getId(), false);
        }

        UserEntity user = new UserEntity();
        user.setUserCode(userCode);
        user.setUserName(userName);
        user.setDisplayName(displayName);
        user.setEmail(trimToNull(cmd.getEmail()));
        user.setMobile(trimToNull(cmd.getMobile()));
        user.setExtAttrs(mergeExtAttrs(null, cmd));
        user.setStatus("active");
        // password_hash 留空：外部账号无本地密码
        user.setCreatedAt(LocalDateTime.now());
        user.setUpdatedAt(LocalDateTime.now());
        userRepository.insert(user);
        LOGGER.info("【组织同步】新建外部用户 | userId={} | userCode={}", user.getId(), userCode);
        return new SyncResult(user.getId(), true);
    }

    /** 合并 ext_attrs，仅覆盖本次提供的外部属性键，保留其它键。 */
    static String mergeExtAttrs(String existingJson, OrgUserSyncCommand cmd) {
        JSONObject obj = new JSONObject();
        if (existingJson != null && !existingJson.isBlank()) {
            try {
                JSONObject parsed = JSONUtil.parseObj(existingJson);
                if (parsed != null) {
                    obj = parsed;
                }
            } catch (Exception ignored) {
                // 历史脏数据：重建 ext_attrs，不阻断同步
            }
        }
        putIfPresent(obj, "department", cmd.getDepartment());
        putIfPresent(obj, "jobLevel", cmd.getJobLevel());
        putIfPresent(obj, "syncSource", cmd.getSource());
        return obj.isEmpty() ? null : obj.toString();
    }

    private static void putIfPresent(JSONObject obj, String key, String value) {
        if (value != null && !value.isBlank()) {
            obj.set(key, value.trim());
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String trimToNull(String s) {
        return isBlank(s) ? null : s.trim();
    }
}
