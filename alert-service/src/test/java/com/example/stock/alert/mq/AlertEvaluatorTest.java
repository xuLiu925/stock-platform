package com.example.stock.alert.mq;

import com.example.stock.alert.entity.PriceAlert;
import com.example.stock.alert.mapper.PriceAlertMapper;
import com.example.stock.alert.service.AlertRuleCache;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.kafka.core.KafkaTemplate;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AlertEvaluatorTest {

    private final AlertRuleCache cache = mock(AlertRuleCache.class);
    private final PriceAlertMapper mapper = mock(PriceAlertMapper.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, Object> kafka = mock(KafkaTemplate.class);
    private final AlertEvaluator evaluator = new AlertEvaluator(cache, mapper, kafka, Clock.systemUTC());

    private static PriceAlert alert(long id, String dir, String target) {
        PriceAlert a = new PriceAlert();
        a.setId(id);
        a.setUserId(901L);
        a.setSymbol("AAPL");
        a.setDirection(dir);
        a.setTargetPrice(new BigDecimal(target));
        a.setStatus(PriceAlert.ACTIVE);
        return a;
    }

    private static PriceTick tick(String price) {
        return new PriceTick("AAPL", new BigDecimal(price), Instant.parse("2026-12-10T15:00:00Z"), 1, true);
    }

    @Test
    void matchesIsInclusive() {
        assertThat(alert(1, "ABOVE", "100").matches(new BigDecimal("100.0000"))).isTrue();
        assertThat(alert(1, "ABOVE", "100").matches(new BigDecimal("99.99"))).isFalse();
        assertThat(alert(1, "BELOW", "100").matches(new BigDecimal("100"))).isTrue();
        assertThat(alert(1, "BELOW", "100").matches(new BigDecimal("100.01"))).isFalse();
    }

    @Test
    void sendsNotificationBeforeMarkingTriggered() throws Exception {
        PriceAlert a = alert(7, "ABOVE", "100");
        when(cache.active("AAPL")).thenReturn(List.of(a, alert(8, "BELOW", "90")));
        when(kafka.send(any(String.class), any(String.class), any())).thenReturn(CompletableFuture.completedFuture(null));
        when(mapper.markTriggered(eq(7L), any(), any())).thenReturn(1);

        evaluator.onTick(tick("100.5"));

        InOrder order = inOrder(kafka, mapper, cache);
        order.verify(kafka).send(eq(Topics.ALERT_NOTIFICATIONS), eq("901"), any(AlertNotification.class));
        order.verify(mapper).markTriggered(eq(7L), eq(new BigDecimal("100.5")), any());
        order.verify(cache).remove(a);
        verify(mapper, never()).markTriggered(eq(8L), any(), any());   // BELOW 90 不满足
    }

    @Test
    void sendFailureLeavesAlertActiveForRetry() {
        when(cache.active("AAPL")).thenReturn(List.of(alert(7, "ABOVE", "100")));
        when(kafka.send(any(String.class), any(String.class), any()))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));

        assertThatThrownBy(() -> evaluator.onTick(tick("101"))).isInstanceOf(Exception.class);
        verify(mapper, never()).markTriggered(anyLong(), any(), any());   // 状态没改，重试时还能触发
    }

    @Test
    void notificationMessageMarksSimulated() {
        String m = NotificationConsumer.message(new AlertNotification(1, 901, "AAPL", "ABOVE",
                new BigDecimal("100.0000"), new BigDecimal("100.5000"), Instant.now()));
        assertThat(m).isEqualTo("AAPL 涨到 100：模拟价 100.5（模拟行情，非真实价格）");
    }
}
