package com.airag.application.notification;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 通知发送门面：把一条业务通知扇出到所有启用的渠道（站内信 + 可选邮件）与所有收件人。
 *
 * <p><b>旁路原则</b>：通知是审批的旁路动作，任何渠道/收件人的失败都吞掉并记日志，
 * 绝不把异常抛回业务主流程——绝不能因为通知失败导致状态已跃迁但接口报错。</p>
 */
@Service
public class NotificationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(NotificationService.class);

    private final List<NotificationChannel> channels;

    public NotificationService(List<NotificationChannel> channels) {
        this.channels = channels;
    }

    /**
     * 发送通知。每个收件人 × 每个启用渠道独立投递，单个失败不影响其余。
     *
     * @param message 通知内容（含收件人列表）
     * @return 成功投递的"收件人×渠道"次数（仅用于观测/测试）
     */
    public int send(NotificationMessage message) {
        if (message == null || message.getRecipientIds().isEmpty()) {
            return 0;
        }
        int delivered = 0;
        for (NotificationChannel channel : channels) {
            if (!channel.isEnabled()) {
                continue;
            }
            for (Long recipientId : message.getRecipientIds()) {
                try {
                    channel.deliver(message, recipientId);
                    delivered++;
                } catch (Exception e) {
                    LOGGER.warn("【通知】投递失败（已降级）| channel={} | recipient={} | type={} | msg={}",
                            channel.name(), recipientId, message.getType(), e.getMessage());
                }
            }
        }
        return delivered;
    }
}
