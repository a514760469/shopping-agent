package ai.lifo.spai.shopping.debug;

import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 内存调用链路收集器。
 * <p>
 * 设计取舍：调试工具优先简单可用，不落库、不引入 OTel 依赖。
 * 每个 threadId 保留最近 {@value #MAX_EVENTS_PER_THREAD} 条事件，
 * 全局最多保留 {@value #MAX_THREADS} 个线程，超出按最后活跃时间淘汰。
 * 重启即清空，符合"调试"定位；需要持久化时再换 MySQL 实现。
 *
 * @author zhanglifeng
 * @since 2026-12-06
 */
@Component
public class TraceCollector {

    private static final int MAX_EVENTS_PER_THREAD = 2000;
    private static final int MAX_THREADS = 200;

    private final ConcurrentHashMap<String, ConcurrentLinkedDeque<TraceEvent>> traces = new ConcurrentHashMap<>();
    private final AtomicLong idGen = new AtomicLong();

    public void record(String threadId, String type, String name, String agent, String node, Map<String, Object> data) {
        if (threadId == null) {
            return;
        }
        long id = idGen.incrementAndGet();
        TraceEvent event = new TraceEvent(id, threadId, type, name, System.currentTimeMillis(), agent, node, data);
        ConcurrentLinkedDeque<TraceEvent> events = traces.computeIfAbsent(threadId, k -> new ConcurrentLinkedDeque<>());
        events.addLast(event);
        while (events.size() > MAX_EVENTS_PER_THREAD) {
            events.pollFirst();
        }
        evictOldThreads();
    }

    public List<TraceEvent> getTrace(String threadId) {
        ConcurrentLinkedDeque<TraceEvent> events = traces.get(threadId);
        return events == null ? List.of() : List.copyOf(events);
    }

    /** 按最后活跃时间倒序返回所有有记录的 threadId。 */
    public List<String> getThreadIds() {
        return traces.entrySet().stream()
                .sorted(Comparator.comparingLong((Map.Entry<String, ConcurrentLinkedDeque<TraceEvent>> e) -> {
                    TraceEvent last = e.getValue().peekLast();
                    return last != null ? last.timestampMs() : 0L;
                }).reversed())
                .map(Map.Entry::getKey)
                .toList();
    }

    public void clear(String threadId) {
        if (threadId == null) {
            traces.clear();
        } else {
            traces.remove(threadId);
        }
    }

    private void evictOldThreads() {
        int excess = traces.size() - MAX_THREADS;
        if (excess <= 0) {
            return;
        }
        traces.entrySet().stream()
                .sorted(Comparator.comparingLong(e -> {
                    TraceEvent last = e.getValue().peekLast();
                    return last != null ? last.timestampMs() : 0L;
                }))
                .limit(excess)
                .map(Map.Entry::getKey)
                .toList()
                .forEach(traces::remove);
    }
}
