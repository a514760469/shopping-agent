package ai.lifo.spai.shopping.debug;

import java.util.Map;

/**
 * 单条调用链路事件。由 TraceCollector 在 SSE 帧流经 ChatController 时记录，
 * 供 /debug.html 瀑布流可视化消费。
 *
 * @param type  事件类型：REQUEST / ROUTER / TOOL_CALL / TOOL_RESULT / HITL / ERROR / DONE
 * @param name  可读名称，如 "route:GUIDE"、"call:productRagSearch"
 * @param agent 产生该事件的 Agent 名（子图节点），父图事件为 null
 * @param node  产生该事件的图节点名
 * @param data  事件载荷（工具参数、结果、路由值等），已剔除 type/node/agent
 */
public record TraceEvent(
        long id,
        String threadId,
        String type,
        String name,
        long timestampMs,
        String agent,
        String node,
        Map<String, Object> data
) {
}
