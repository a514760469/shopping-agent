package ai.lifo.spai.shopping.tool;

import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.agent.tools.ToolContextConstants;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * @author zhanglifeng
 * @since 2026-12-30
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SessionEvidenceTool {


    private static final int MAX_ENTRIES = 30;

    private static final String TOOL_NAME = "sessionEvidence";

    // 必须用 ObjectProvider 延迟解析：agent bean 的构建依赖本工具，
    // 直接注入 List<ReactAgent> 会形成循环依赖
    private final ObjectProvider<ReactAgent> agents;

    private final ObjectMapper objectMapper;

    @Tool(name = TOOL_NAME, description = """
            查看本会话所有助手实际执行过的工具调用证据（哪个助手、调了什么工具、参数、返回结果）。
            当需要核实历史回复的真实性，或你的查询结果与历史内容冲突时调用，以本工具返回为准。""")
    public String sessionEvidence(ToolContext ctx) {

        RunnableConfig config = (RunnableConfig) ctx.getContext().get(ToolContextConstants.AGENT_CONFIG_CONTEXT_KEY);

        String threadId = config.threadId().orElseThrow();
        String parent = parentThreadId(threadId);

        List<String> entries = new ArrayList<>();
        // 子图可能重复回灌历史，按 callId 去重
        Set<String> seenCallIds = new HashSet<>();

        for (ReactAgent agent : agents) {
            RunnableConfig childConfig = RunnableConfig.builder()
                    .threadId(parent + "_subgraph_" + agent.name()).build();

            List<?> messages = agent.getAndCompileGraph().stateOf(childConfig)
                    .map(s -> s.state().<List<?>>value("messages").orElse(List.of()))
                    .orElse(List.of());

            Map<String, AssistantMessage.ToolCall> calls = new HashMap<>();
            for (Object m : messages) {
                if (m instanceof AssistantMessage a && a.hasToolCalls()) {
                    a.getToolCalls().forEach(tc -> calls.put(tc.id(), tc));
                }
                else if (m instanceof ToolResponseMessage t) {
                    for (var r : t.getResponses()) {
                        // 证据工具自身的调用不记入证据，否则每次调用都会引用上一次的完整输出，列表滚雪球
                        if (TOOL_NAME.equals(r.name())) {
                            continue;
                        }
                        if (!seenCallIds.add(r.id())) {
                            continue;
                        }
                        AssistantMessage.ToolCall tc = calls.get(r.id());
                        entries.add("[%s] %s(%s) → %s".formatted(
                                agent.name(), r.name(),
                                brief(tc == null ? "" : tc.arguments(), 60),
                                brief(r.responseData(), 100)));
                    }
                }
            }
        }
        if (entries.isEmpty()) {
            return "{\"status\":\"empty\",\"message\":\"本会话尚无已完成的工具调用\"}";
        }
        List<String> tail = entries.subList(Math.max(0, entries.size() - MAX_ENTRIES), entries.size());
        return String.join("\n", tail);
    }

    private static String parentThreadId(String threadId) {
        int i = threadId.indexOf("_subgraph_");
        return i > 0 ? threadId.substring(0, i) : threadId;
    }

    /** 粗摘要：JSON 可解析时取结论字段，否则截断。先粗后细，够用再优化 */
    private String brief(String raw, int max) {
        if (raw == null || raw.isBlank()) {
            return "";
        }

        try {
            JsonNode node = objectMapper.readTree(raw);
            if (node.isArray() && !node.isEmpty()) {
                JsonNode first = node.get(0);
                return "%d条, 首条: %s".formatted(node.size(),
                        first.path("title").asText(first.toString()));
            }

            if (node.isObject()) {
                String status = node.path("status").asText("");
                String message = node.path("message").asText("");
                if (!status.isEmpty() || !message.isEmpty()) {
                    return (status + " " + message).trim();
                }
            }
        }
        catch (Exception ignored) { }

        return raw.length() <= max ? raw : raw.substring(0, max) + "...";
    }

}
