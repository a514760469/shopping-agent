package ai.lifo.spai.shopping.debug;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Agent 调试控制台后端。
 * <pre>
 * GET    /debug/threads           → 有链路记录的会话列表（按最近活跃排序）
 * GET    /debug/trace?threadId=   → 某会话的完整事件流
 * DELETE /debug/trace?threadId=   → 清空某会话（不传则清空全部）
 * </pre>
 *
 * @author zhanglifeng
 * @since 2026-12-06
 */
@RestController
@RequestMapping("/debug")
@RequiredArgsConstructor
public class DebugController {

    private final TraceCollector traceCollector;

    @GetMapping("/threads")
    public List<Map<String, Object>> threads() {
        return traceCollector.getThreadIds().stream()
                .map(this::threadSummary)
                .toList();
    }

    @GetMapping("/trace")
    public List<TraceEvent> trace(@RequestParam String threadId) {
        return traceCollector.getTrace(threadId);
    }

    @DeleteMapping("/trace")
    public void clear(@RequestParam(required = false) String threadId) {
        traceCollector.clear(threadId);
    }

    private Map<String, Object> threadSummary(String threadId) {
        List<TraceEvent> events = traceCollector.getTrace(threadId);
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("threadId", threadId);
        info.put("eventCount", events.size());
        if (!events.isEmpty()) {
            info.put("startTime", events.get(0).timestampMs());
            info.put("endTime", events.get(events.size() - 1).timestampMs());
            events.stream()
                    .filter(e -> "ROUTER".equals(e.type()))
                    .findFirst()
                    .ifPresent(e -> info.put("route", e.data().get("route")));
            boolean hasError = events.stream().anyMatch(e -> "ERROR".equals(e.type()));
            info.put("hasError", hasError);
            boolean hasHitl = events.stream().anyMatch(e -> "HITL".equals(e.type()));
            info.put("hasHitl", hasHitl);
        }
        return info;
    }
}
