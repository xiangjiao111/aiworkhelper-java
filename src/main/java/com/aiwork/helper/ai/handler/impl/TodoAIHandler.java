package com.aiwork.helper.ai.handler.impl;

import com.aiwork.helper.ai.handler.AIHandler;
import com.aiwork.helper.config.DashScopeProperties;
import com.aiwork.helper.dto.request.TodoListRequest;
import com.aiwork.helper.dto.request.TodoRequest;
import com.aiwork.helper.dto.response.TodoListResponse;
import com.aiwork.helper.entity.enums.TodoStatus;
import com.aiwork.helper.service.TodoService;
import com.aiwork.helper.service.UserService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.List;

/**
 * 待办事项AI处理器
 * 对应Go版本: internal/logic/chatinternal/todohandler.go TodoHandle
 *
 * 处理待办相关的AI请求,如创建待办、查询待办等
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TodoAIHandler implements AIHandler {

    private final TodoService todoService;
    private final UserService userService;
    private final DashScopeProperties dashScopeProperties;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate = new RestTemplate();

    @Override
    public String getName() {
        return "todo";
    }

    @Override
    public String getDescription() {
        return "suitable for todo processing, such as todo creation, query, modification, deletion, etc. " +
                "Use when user wants to: create/add todo, find/query/list todos, update todo, delete todo, " +
                "or asks about '待办', '任务', 'task' related operations";
    }

    @Override
    public String handle(String userId, String userInput, String conversationId) {
        log.info("Todo处理器处理请求: userId={}, input={}", userId, userInput);

        try {
            // 使用LLM分析用户意图并提取参数
            String intentJson = analyzeIntent(userInput);
            JsonNode intent = objectMapper.readTree(intentJson);

            String action = intent.path("action").asText();
            JsonNode params = intent.path("parameters");

            log.info("识别的操作: action={}, params={}", action, params);

            // 根据操作类型调用相应的Service方法
            return switch (action) {
                case "add" -> handleAddTodo(userId, params);
                case "find", "list", "query" -> handleFindTodo(userId, params);
                case "update" -> handleUpdateTodo(userId, params);
                case "delete" -> handleDeleteTodo(userId, params);
                default -> "抱歉,我不确定您想对待办进行什么操作。您可以说'创建待办'、'查询待办'、'更新待办'或'删除待办'。";
            };

        } catch (Exception e) {
            log.error("Todo处理失败: userId={}, input={}", userId, userInput, e);
            return "抱歉,处理待办请求时发生错误: " + e.getMessage();
        }
    }

    /**
     * 使用LLM分析用户意图并提取参数
     */
    private String analyzeIntent(String userInput) throws Exception {
        String prompt = String.format("""
                分析以下用户输入，提取待办操作意图和参数。

                用户输入: %s

                请返回JSON格式，包含以下字段:
                {
                  "action": "add|find|list|query|update|delete",
                  "parameters": {
                    "title": "待办标题(仅add/update需要)",
                    "desc": "待办描述(可��)",
                    "deadlineAt": "截止时间戳秒(可选,如'明天'转换为对应时间戳)",
                    "executeIds": ["执行人ID列表(可选)"],
                    "id": "待办ID(update/delete需要)",
                    "startTime": "查询开始时间戳(find/list可选)",
                    "endTime": "查询结束时间戳(find/list可选)"
                  }
                }

                注意:
                - 如果用户说"创建"、"新建"、"添加"待办,action为"add"
                - 如果用户说"查询"、"查找"、"我的待办"、"有哪些待办",action为"find"或"list"
                - 如果涉及时间词(如"明天"、"下周"),将其转换为Unix时间戳(秒)
                - 当前时间戳: %d秒
                - 只返回JSON,不要其他说明文字
                """, userInput, System.currentTimeMillis() / 1000);

        return callLLM(prompt);
    }

    /**
     * 调用LLM API
     */
    private String callLLM(String prompt) throws Exception {
        ObjectNode requestBody = objectMapper.createObjectNode();
        requestBody.put("model", dashScopeProperties.getChat().getModel());

        ObjectNode message = objectMapper.createObjectNode();
        message.put("role", "user");
        message.put("content", prompt);

        requestBody.putArray("messages").add(message);
        requestBody.put("temperature", 0.1);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Authorization", "Bearer " + dashScopeProperties.getApiKey());

        HttpEntity<String> request = new HttpEntity<>(
                objectMapper.writeValueAsString(requestBody), headers);

        String url = dashScopeProperties.getBaseUrl() + "/chat/completions";
        ResponseEntity<String> response = restTemplate.postForEntity(url, request, String.class);

        JsonNode responseJson = objectMapper.readTree(response.getBody());
        String content = responseJson
                .path("choices")
                .path(0)
                .path("message")
                .path("content")
                .asText();

        // 提取JSON部分
        if (content.contains("```json")) {
            int start = content.indexOf("```json") + 7;
            int end = content.indexOf("```", start);
            if (end > start) {
                return content.substring(start, end).trim();
            }
        }

        return content;
    }

    /**
     * 处理创建待办
     */
    private String handleAddTodo(String userId, JsonNode params) {
        try {
            TodoRequest request = new TodoRequest();
            request.setTitle(params.path("title").asText("未命名待办"));
            request.setDesc(params.path("desc").asText(""));

            // 处理截止时间
            long deadlineAt = params.path("deadlineAt").asLong(0);
            if (deadlineAt == 0) {
                // 默认设置为明天
                deadlineAt = System.currentTimeMillis() / 1000 + 86400;
            }
            request.setDeadlineAt(deadlineAt);

            // 处理执行人ID列表
            JsonNode executeIdsNode = params.path("executeIds");
            if (executeIdsNode.isArray() && !executeIdsNode.isEmpty()) {
                ArrayNode arrayNode = (ArrayNode) executeIdsNode;
                List<String> executeIds = new ArrayList<>();
                for (int i = 0; i < arrayNode.size(); i++) {
                    executeIds.add(arrayNode.get(i).asText());
                }
                request.setExecuteIds(executeIds);
            } else {
                // 默认执行人为当前用户
                request.setExecuteIds(List.of(userId));
            }

            request.setStatus(TodoStatus.PENDING.getValue());

            String todoId = todoService.create(request);
            return String.format("待办创建成功!\n标题: %s\n待办ID: %s",
                    request.getTitle(), todoId);

        } catch (Exception e) {
            log.error("创建待办失败", e);
            return "创建待办失败: " + e.getMessage();
        }
    }

    /**
     * 处理查询待办
     */
    private String handleFindTodo(String userId, JsonNode params) {
        try {
            // 获取查询参数
            Long startTime = params.path("startTime").isNumber() ?
                    params.path("startTime").asLong() : null;
            Long endTime = params.path("endTime").isNumber() ?
                    params.path("endTime").asLong() : null;

            // 构建查询请求
            TodoListRequest listRequest = new TodoListRequest();
            listRequest.setStartTime(startTime);
            listRequest.setEndTime(endTime);
            listRequest.setPage(1);
            listRequest.setCount(10);

            // 调用Service查询待办列表
            TodoListResponse listResponse = todoService.list(listRequest);

            if (listResponse.getData() == null || listResponse.getData().isEmpty()) {
                return "您当前没有待办事项。";
            }

            var todos = listResponse.getData();

            // 格式化输出待办列表
            StringBuilder result = new StringBuilder("您的待办事项:\n\n");
            int index = 1;
            for (var todo : todos) {
                result.append(String.format("%d. %s\n", index++, todo.getTitle()));
                result.append(String.format("   状态: %s\n",
                        TodoStatus.fromValue(todo.getTodoStatus()).getDescription()));
                result.append(String.format("   截止时间: %s\n",
                        formatTimestamp(todo.getDeadlineAt())));
                if (todo.getDesc() != null && !todo.getDesc().isEmpty()) {
                    result.append(String.format("   描述: %s\n", todo.getDesc()));
                }
                result.append("\n");
            }

            return result.toString();

        } catch (Exception e) {
            log.error("查询待办失败", e);
            return "查询待办失败: " + e.getMessage();
        }
    }

    /**
     * 处理更新待办
     */
    private String handleUpdateTodo(String userId, JsonNode params) {
        // TODO: 实现待办更新功能
        return "待办更新功能正在开���中...";
    }

    /**
     * 处理删除待办
     */
    private String handleDeleteTodo(String userId, JsonNode params) {
        try {
            String todoId = params.path("id").asText();
            if (todoId.isEmpty()) {
                return "请提供要删除的待办ID";
            }

            todoService.delete(todoId);
            return "待办已删除: " + todoId;

        } catch (Exception e) {
            log.error("删除待办失败", e);
            return "删除待办失败: " + e.getMessage();
        }
    }

    /**
     * 格式化时间戳为可读字符串
     */
    private String formatTimestamp(Integer timestamp) {
        if (timestamp == null || timestamp == 0) {
            return "未设置";
        }
        long millis = timestamp * 1000L;
        java.time.Instant instant = java.time.Instant.ofEpochMilli(millis);
        java.time.LocalDateTime dateTime = java.time.LocalDateTime.ofInstant(
                instant, java.time.ZoneId.systemDefault());
        return dateTime.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
    }

    /**
     * 格式化时间戳为可读字符串 (Long 版本)
     */
    private String formatTimestamp(Long timestamp) {
        if (timestamp == null || timestamp == 0) {
            return "未设置";
        }
        long millis = timestamp * 1000L;
        java.time.Instant instant = java.time.Instant.ofEpochMilli(millis);
        java.time.LocalDateTime dateTime = java.time.LocalDateTime.ofInstant(
                instant, java.time.ZoneId.systemDefault());
        return dateTime.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
    }
}
