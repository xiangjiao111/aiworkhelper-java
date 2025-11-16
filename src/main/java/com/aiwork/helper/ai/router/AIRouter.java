package com.aiwork.helper.ai.router;

import com.aiwork.helper.ai.handler.AIHandler;
import com.aiwork.helper.config.DashScopeProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * AI智能路由器
 * 对应Go版本: pkg/langchain/router/router.go Router结构体
 *
 * 使用LLM分析用户输入并选择最合适的Handler来处理请求
 */
@Slf4j
@Component
public class AIRouter {

    private final DashScopeProperties dashScopeProperties;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate = new RestTemplate();

    /**
     * 注册的处理器列表
     */
    private final Map<String, AIHandler> handlers = new HashMap<>();

    /**
     * 默认处理器(当没有合适的Handler时使用)
     */
    private AIHandler defaultHandler;

    public AIRouter(DashScopeProperties dashScopeProperties, ObjectMapper objectMapper) {
        this.dashScopeProperties = dashScopeProperties;
        this.objectMapper = objectMapper;
    }

    /**
     * 注册Handler
     */
    public void registerHandler(AIHandler handler) {
        handlers.put(handler.getName(), handler);
        log.info("注册AI处理器: name={}, description={}", handler.getName(), handler.getDescription());
    }

    /**
     * 设置默认Handler
     */
    public void setDefaultHandler(AIHandler handler) {
        this.defaultHandler = handler;
        log.info("设置默认AI处理器: name={}", handler.getName());
    }

    /**
     * 路由用户请求到合适的Handler
     * 对应Go版本: router.Call方法
     *
     * @param userId 用户ID
     * @param userInput 用户输入
     * @param conversationId 会话ID
     * @return 处理结果
     */
    public String route(String userId, String userInput, String conversationId) {
        try {
            log.info("路由AI请求: userId={}, input={}", userId, userInput);

            // 如果没有注册任何Handler,使用默认Handler
            if (handlers.isEmpty()) {
                if (defaultHandler != null) {
                    return defaultHandler.handle(userId, userInput, conversationId);
                } else {
                    return "抱歉,当前没有可用的处理器。";
                }
            }

            // 使用LLM分析用户输入并选择合适的Handler
            String selectedHandler = selectHandler(userInput);

            log.info("选择的处理器: {}", selectedHandler);

            // 根据选择的Handler处理请求
            if (selectedHandler != null && handlers.containsKey(selectedHandler)) {
                return handlers.get(selectedHandler).handle(userId, userInput, conversationId);
            } else {
                // 没有找到合适的Handler,使用默认Handler
                if (defaultHandler != null) {
                    return defaultHandler.handle(userId, userInput, conversationId);
                } else {
                    return "抱歉,我不确定如何处理您的请求。";
                }
            }

        } catch (Exception e) {
            log.error("路由请求失败: userId={}, input={}", userId, userInput, e);
            return "抱歉,处理请求时发生错误: " + e.getMessage();
        }
    }

    /**
     * 使用LLM选择合适的Handler
     * 对应Go版本: router_prompt.go中的路由逻辑
     *
     * @param userInput 用户输入
     * @return 选中的Handler名称,如果没有合适的则返回null
     */
    private String selectHandler(String userInput) {
        try {
            // 构建Handler列表描述
            StringBuilder handlerDescriptions = new StringBuilder();
            for (AIHandler handler : handlers.values()) {
                handlerDescriptions.append(String.format("- %s: %s\n",
                        handler.getName(), handler.getDescription()));
            }

            // 构建路由选择提示词(对应Go版本的MULTI_PROMPT_ROUTER_TEMPLATE)
            String prompt = buildRoutingPrompt(userInput, handlerDescriptions.toString());

            // 调用LLM进行路由决策
            String llmResponse = callLLM(prompt);

            // 解析LLM响应,提取Handler名称
            return parseHandlerName(llmResponse);

        } catch (Exception e) {
            log.error("选择Handler失败", e);
            return null;
        }
    }

    /**
     * 构建路由选择提示词
     */
    private String buildRoutingPrompt(String userInput, String handlerDescriptions) {
        return String.format("""
                Given a raw text input to a language model select the model prompt best suited for
                the input. You will be given the names of the available prompts and a description of
                what the prompt is best suited for.

                Return a JSON object formatted like:
                {
                  "destination": "handler_name",
                  "reason": "why this handler is selected"
                }

                REMEMBER: "destination" MUST be one of the candidate prompt names specified below OR
                it can be "DEFAULT" if the input is not well suited for any of the candidate prompts.

                << CANDIDATE PROMPTS >>
                %s

                << INPUT >>
                %s

                Please respond with ONLY the JSON object, no additional text.
                """, handlerDescriptions, userInput);
    }

    /**
     * 调用LLM API
     */
    private String callLLM(String prompt) throws Exception {
        // 构建请求
        ObjectNode requestBody = objectMapper.createObjectNode();
        requestBody.put("model", dashScopeProperties.getChat().getModel());

        // 构建messages数组
        ObjectNode message = objectMapper.createObjectNode();
        message.put("role", "user");
        message.put("content", prompt);

        requestBody.putArray("messages").add(message);
        requestBody.put("temperature", 0.1); // 使用较低的温度以获得更确定的结果

        // 设置请求头
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Authorization", "Bearer " + dashScopeProperties.getApiKey());

        HttpEntity<String> request = new HttpEntity<>(
                objectMapper.writeValueAsString(requestBody), headers);

        // 调用API
        String url = dashScopeProperties.getBaseUrl() + "/chat/completions";
        ResponseEntity<String> response = restTemplate.postForEntity(url, request, String.class);

        // 解析响应
        JsonNode responseJson = objectMapper.readTree(response.getBody());
        return responseJson
                .path("choices")
                .path(0)
                .path("message")
                .path("content")
                .asText();
    }

    /**
     * 从LLM响应中解析Handler名称
     */
    private String parseHandlerName(String llmResponse) {
        try {
            // 尝试提取JSON部分
            String jsonStr = llmResponse;

            // 如果响应被```json包裹,提取JSON部分
            if (llmResponse.contains("```json")) {
                int start = llmResponse.indexOf("```json") + 7;
                int end = llmResponse.indexOf("```", start);
                if (end > start) {
                    jsonStr = llmResponse.substring(start, end).trim();
                }
            } else if (llmResponse.contains("```")) {
                int start = llmResponse.indexOf("```") + 3;
                int end = llmResponse.indexOf("```", start);
                if (end > start) {
                    jsonStr = llmResponse.substring(start, end).trim();
                }
            }

            // 解析JSON
            JsonNode jsonNode = objectMapper.readTree(jsonStr);
            String destination = jsonNode.path("destination").asText();

            // 如果是DEFAULT或者空,返回null
            if (destination == null || destination.isEmpty() || destination.equalsIgnoreCase("DEFAULT")) {
                return null;
            }

            return destination;

        } catch (Exception e) {
            log.warn("解析Handler名称失败: response={}", llmResponse, e);
            return null;
        }
    }

    /**
     * 获取所有注册的Handler名称列表
     */
    public List<String> getRegisteredHandlers() {
        return new ArrayList<>(handlers.keySet());
    }
}
