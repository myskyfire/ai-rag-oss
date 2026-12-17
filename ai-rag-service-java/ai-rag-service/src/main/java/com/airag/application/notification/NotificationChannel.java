package com.airag.application.notification;

/** 通知渠道：各渠道实现只负责投递，不感知业务编排与失败降级。 */
public interface NotificationChannel {

    /** 渠道标识（日志用）。 */
    String name();

    /** 是否启用（未配置的渠道返回 false，编排层据此跳过）。 */
    boolean isEnabled();

    /**
     * 投递通知到指定收件人。
     *
     * @param message     通知内容
     * @param recipientId 收件人内部 userId
     */
    void deliver(NotificationMessage message, Long recipientId);
}
