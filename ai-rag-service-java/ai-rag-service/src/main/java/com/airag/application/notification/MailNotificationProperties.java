package com.airag.application.notification;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 邮件通知配置（审批通知的邮件渠道）。
 *
 * <p>默认关闭；未来接入邮件服务器时，只需在配置中开启开关并填好标准 spring.mail.* 即可发信，
 * 无需改代码。SMTP 连接参数复用 Spring Boot 的 {@code spring.mail.host/port/username/password}，
 * 本类只管业务开关、收发件地址与超时。</p>
 */
@ConfigurationProperties(prefix = "rag.notification.mail")
public class MailNotificationProperties {

    /** 邮件渠道总开关，默认关闭。 */
    private boolean enabled = false;

    /** 发件人地址；为空时回退到 spring.mail.username。 */
    private String from;

    /** 邮件主题前缀，便于收件方过滤。 */
    private String subjectPrefix = "[AI-RAG]";

    /** 单封邮件内容长度上限（超出截断），防超大正文。 */
    private int maxContentLength = 2000;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getFrom() { return from; }
    public void setFrom(String from) { this.from = from; }
    public String getSubjectPrefix() { return subjectPrefix; }
    public void setSubjectPrefix(String subjectPrefix) { this.subjectPrefix = subjectPrefix; }
    public int getMaxContentLength() { return maxContentLength; }
    public void setMaxContentLength(int maxContentLength) { this.maxContentLength = maxContentLength; }
}
