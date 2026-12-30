package ai.lifo.spai.shopping.creds;

import ai.lifo.spai.shopping.store.LedgerStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;

import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 工具耗时从 meterRegistry.timer 手埋换成 Observation 后的序列兼容性测试（不起 Spring）：
 * 指标名与 tool/outcome 标签须与原手埋一致，percentiles-histogram 仍按该名命中。
 * handler 额外引入的 error 标签与 .active 家族在此一并输出留档。
 */
class IdempotentToolCallbackObservationTest {

    private final PrometheusMeterRegistry meterRegistry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);

    IdempotentToolCallbackObservationTest() {
        // 等价于 management.metrics.distribution.percentiles-histogram.shopping.tool.duration=true
        meterRegistry.config().meterFilter(new MeterFilter() {
            @Override
            public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig config) {
                return "shopping.tool.duration".equals(id.getName())
                        ? DistributionStatisticConfig.builder().percentilesHistogram(true).build().merge(config)
                        : config;
            }
        });
    }

    private ObservationRegistry observationRegistry() {
        ObservationRegistry registry = ObservationRegistry.create();
        registry.observationConfig().observationHandler(new DefaultMeterObservationHandler(meterRegistry));
        return registry;
    }

    private IdempotentToolCallback callback(String toolName, String result, Throwable toThrow) {
        ToolCallback delegate = mock(ToolCallback.class);
        when(delegate.getToolDefinition())
                .thenReturn(DefaultToolDefinition.builder().name(toolName).description("t").inputSchema("{}").build());
        if (toThrow != null) {
            when(delegate.call(anyString(), any(ToolContext.class))).thenThrow(toThrow);
        }
        else {
            when(delegate.call(anyString(), any(ToolContext.class))).thenReturn(result);
        }
        return new IdempotentToolCallback(delegate, mock(LedgerStore.class), new ObjectMapper(),
                meterRegistry, observationRegistry());
    }

    @Test
    void keepsMeterNameTagsAndBucketSeries() {
        callback("getProductDetails", "{\"status\":\"success\"}", null).call("{}", new ToolContext(Map.of()));

        Timer success = meterRegistry.get("shopping.tool.duration")
                .tag("tool", "getProductDetails").tag("outcome", "success").timer();
        assertEquals(1L, success.count());
        assertNull(meterRegistry.find("shopping.tool.duration").tag("outcome", "error").timer(),
                "start 时写入的占位 outcome 不应残留第二条序列");

        String scrape = meterRegistry.scrape();
        System.out.println("--- shopping_tool_duration scrape ---");
        System.out.println(scrape.lines()
                .filter(l -> l.contains("shopping_tool_duration"))
                .filter(l -> l.contains("getProductDetails"))
                .collect(Collectors.joining("\n")));

        assertNotNull(line(scrape, "shopping_tool_duration_seconds_bucket", "tool=\"getProductDetails\"", "outcome=\"success\""),
                "timer 名未变，percentiles-histogram 应继续产出 bucket");
        assertNotNull(line(scrape, "shopping_tool_duration_seconds_count",
                "tool=\"getProductDetails\"", "outcome=\"success\"", "error=\"none\""));
    }

    @Test
    void failingCallRecordsErrorOutcome() {
        assertThrows(IllegalStateException.class, () ->
                callback("getProductReviews", null, new IllegalStateException("boom"))
                        .call("{}", new ToolContext(Map.of())));

        Timer failed = meterRegistry.get("shopping.tool.duration")
                .tag("tool", "getProductReviews").tag("outcome", "error").timer();
        assertEquals(1L, failed.count());

        String scrape = meterRegistry.scrape();
        System.out.println("--- failing call scrape ---");
        System.out.println(scrape.lines()
                .filter(l -> l.contains("shopping_tool_duration"))
                .filter(l -> l.contains("getProductReviews"))
                .filter(l -> l.contains("_seconds_count") || l.contains("_seconds_max") || l.contains("active"))
                .collect(Collectors.joining("\n")));

        assertNotNull(line(scrape, "shopping_tool_duration_seconds_count",
                "tool=\"getProductReviews\"", "outcome=\"error\"", "error=\"IllegalStateException\""));
    }

    /** Prometheus 导出按标签名排序，插入序不可依赖，故逐标签匹配 */
    private String line(String scrape, String metric, String... labels) {
        return scrape.lines()
                .filter(l -> l.startsWith(metric + "{"))
                .filter(l -> java.util.Arrays.stream(labels).allMatch(l::contains))
                .findFirst().orElse(null);
    }
}
