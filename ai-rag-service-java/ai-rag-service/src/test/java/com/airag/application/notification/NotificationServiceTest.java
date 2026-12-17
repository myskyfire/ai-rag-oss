package com.airag.application.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NotificationServiceTest {

    private NotificationChannel channel(String name, boolean enabled) {
        NotificationChannel c = mock(NotificationChannel.class);
        when(c.name()).thenReturn(name);
        when(c.isEnabled()).thenReturn(enabled);
        return c;
    }

    private NotificationMessage message(Long... recipients) {
        NotificationMessage.Builder b = NotificationMessage.builder()
                .type("review_submitted").title("t").content("c");
        for (Long r : recipients) {
            b.recipient(r);
        }
        return b.build();
    }

    @Test
    @DisplayName("仅启用渠道投递：收件人 × 启用渠道数")
    void onlyEnabledChannels() {
        NotificationChannel inapp = channel("inapp", true);
        NotificationChannel mail = channel("mail", false);
        NotificationService service = new NotificationService(List.of(inapp, mail));

        int delivered = service.send(message(1L, 2L));

        assertEquals(2, delivered);
        verify(inapp, times(2)).deliver(any(), anyLong());
        verify(mail, times(0)).deliver(any(), anyLong());
    }

    @Test
    @DisplayName("单渠道异常 fail-soft：不影响其它收件人/渠道")
    void failureIsSoft() {
        NotificationChannel bad = channel("bad", true);
        NotificationChannel good = channel("good", true);
        doThrow(new RuntimeException("boom")).when(bad).deliver(any(), anyLong());
        NotificationService service = new NotificationService(List.of(bad, good));

        int delivered = service.send(message(1L, 2L));

        // good 渠道 2 次成功；bad 2 次抛异常被吞
        assertEquals(2, delivered);
        verify(good, times(2)).deliver(any(), anyLong());
    }

    @Test
    @DisplayName("空收件人不投递")
    void emptyRecipients() {
        NotificationChannel inapp = channel("inapp", true);
        NotificationService service = new NotificationService(List.of(inapp));
        assertEquals(0, service.send(message()));
        verify(inapp, times(0)).deliver(any(), anyLong());
    }
}
