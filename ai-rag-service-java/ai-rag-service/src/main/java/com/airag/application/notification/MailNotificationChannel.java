package com.airag.application.notification;

import com.airag.infrastructure.entity.UserEntity;
import com.airag.infrastructure.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * 邮件渠道：未来接入邮件服务器时开启，配置 spring.mail.* + rag.notification.mail.enabled=true 即生效。
 *
 * <p>启动安全：用 {@link ObjectProvider} 延迟取 JavaMailSender——未配置 spring.mail.host 时
 * Boot 不会创建该 bean，直接构造注入会导致启动失败；这里取不到时视为渠道不可用。</p>
 *
 * <p>收件人从 sys_user.email 取，占位邮箱（@placeholder.invalid，见 V1.49.0）跳过，
 * 避免向无真实邮箱的存量用户发信。</p>
 */
@Component
public class MailNotificationChannel implements NotificationChannel {

    private static final Logger LOGGER = LoggerFactory.getLogger(MailNotificationChannel.class);
    private static final String PLACEHOLDER_DOMAIN = "@placeholder.invalid";

    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final MailNotificationProperties properties;
    private final UserRepository userRepository;

    @Value("${spring.mail.username:}")
    private String springMailUsername;

    public MailNotificationChannel(ObjectProvider<JavaMailSender> mailSenderProvider,
                                   MailNotificationProperties properties,
                                   UserRepository userRepository) {
        this.mailSenderProvider = mailSenderProvider;
        this.properties = properties;
        this.userRepository = userRepository;
    }

    @Override
    public String name() { return "mail"; }

    @Override
    public boolean isEnabled() {
        if (!properties.isEnabled()) {
            return false;
        }
        // 开关打开但没配 SMTP bean 时，视为不可用（不阻断启动，只跳过发送）
        return mailSenderProvider.getIfAvailable() != null;
    }

    @Override
    public void deliver(NotificationMessage message, Long recipientId) {
        if (!isEnabled()) {
            return;
        }
        UserEntity user = userRepository.findById(recipientId);
        if (user == null || user.getEmail() == null || user.getEmail().isBlank()
                || user.getEmail().endsWith(PLACEHOLDER_DOMAIN)) {
            LOGGER.debug("【通知-邮件】跳过无有效邮箱的收件人 | userId={}", recipientId);
            return;
        }
        String from = properties.getFrom() != null && !properties.getFrom().isBlank()
                ? properties.getFrom() : springMailUsername;
        try {
            SimpleMailMessage mail = new SimpleMailMessage();
            if (from != null && !from.isBlank()) {
                mail.setFrom(from);
            }
            mail.setTo(user.getEmail());
            mail.setSubject(properties.getSubjectPrefix() + " " + message.getTitle());
            mail.setText(truncate(message.getContent(), properties.getMaxContentLength()));
            mailSenderProvider.getIfAvailable().send(mail);
        } catch (Exception e) {
            // fail-soft：邮件失败绝不阻断审批主流程
            LOGGER.warn("【通知-邮件】发送失败（已降级）| userId={} | msg={}", recipientId, e.getMessage());
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() > max ? value.substring(0, max) : value;
    }
}
