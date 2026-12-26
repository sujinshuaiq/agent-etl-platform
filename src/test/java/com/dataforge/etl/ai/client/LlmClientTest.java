package com.dataforge.etl.ai.client;

import com.dataforge.etl.ai.AiProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LlmClientTest {

    @Test
    void 对话转换保留消息顺序及工具定义且隔离调用方数据() {
        ObjectMapper mapper = new ObjectMapper();
        ArrayNode tools = mapper.createArrayNode();
        List<Map<String, String>> input = List.of(
                Map.of("role", "system", "content", "上下文"),
                Map.of("role", "user", "content", "问题"));
        LlmClient client = new LlmClient(new AiProperties(), mapper) {
            @Override
            public JsonNode chatForCompletion(List<Map<String, Object>> messages, ArrayNode definitions) {
                assertEquals(input, messages);
                assertNotSame(input.get(0), messages.get(0));
                assertSame(tools, definitions);
                return mapper.valueToTree(Map.of("choices", List.of(Map.of("message", Map.of("content", "回答")))));
            }
        };
        assertEquals("回答", client.chat(input, tools));
    }
}
