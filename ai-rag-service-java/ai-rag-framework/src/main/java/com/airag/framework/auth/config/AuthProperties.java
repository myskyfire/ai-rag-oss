package com.airag.framework.auth.config;

import com.airag.framework.auth.model.SimpleLoginUser;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 本地账号配置。
 *
 * <p>构造规则：
 * <ul>
 *   <li>{@code rag.auth.admin} — 管理员账号，在 {@code application.properties} 中配置，长期保留</li>
 *   <li>{@code rag.auth.users} — 测试账号，在 {@code application-dev.properties} 中配置，接入 SSO 后删除</li>
 * </ul>
 *
 * @author Copilot
 * @since 2026-07-01
 */
@Component
@ConfigurationProperties(prefix = "rag.auth")
public class AuthProperties {

    /** 管理员账号（永久保留） */
    private SimpleLoginUser admin = new SimpleLoginUser();

    /** 临时测试账号（dev 环境，接入 SSO 后删除） */
    private List<SimpleLoginUser> users = new ArrayList<>();

    public SimpleLoginUser getAdmin() { return admin; }
    public void setAdmin(SimpleLoginUser admin) { this.admin = admin; }
    public List<SimpleLoginUser> getUsers() { return users; }
    public void setUsers(List<SimpleLoginUser> users) { this.users = users; }

    /** 获取所有有效账号（管理员 + 临时用户） */
    public List<SimpleLoginUser> allUsers() {
        List<SimpleLoginUser> all = new ArrayList<>();
        if (admin.getUsername() != null) {
            all.add(admin);
        }
        all.addAll(users);
        return all;
    }
}
