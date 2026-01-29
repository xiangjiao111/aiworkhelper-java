/**
 * @author: 公众号：IT杨秀才
 * @doc:后端，AI知识进阶，后端面试场景题大全：https://golangstar.cn/
 */
package com.aiwork.helper.ai.handler.impl;

import com.aiwork.helper.ai.handler.AIHandler;
import com.aiwork.helper.ai.knowledge.PDFProcessor;
import com.aiwork.helper.ai.knowledge.VectorStoreService;
import com.aiwork.helper.config.DashScopeProperties;
import com.aiwork.helper.entity.ChatLog;
import com.aiwork.helper.repository.ChatLogRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * author:  公众号：IT杨秀才
 * 后端，AI知识进阶，后端面试场景题大全：https://golangstar.cn/
 * 知识库AI处理器
 * 对应Go版本: internal/logic/chatinternal/knowledge.go Knowledge
 *
 * 功能:
 * - 知识检索问答 (knowledge_retrieval_qa)
 * - 知识库更新 (knowledge_update)
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KnowledgeAIHandler implements AIHandler {

    private final PDFProcessor pdfProcessor;
    private final VectorStoreService vectorStoreService;
    private final DashScopeProperties dashScopeProperties;
    private final ObjectMapper objectMapper;
    private final ChatLogRepository chatLogRepository;
    private final RestTemplate restTemplate = new RestTemplate();

    @Override
    public String getName() {
        return "knowledge";
    }

    @Override
    public String getDescription() {
        return "This is the company's knowledge base. " +
                "Can answer employee consultation questions about company systems such as approval process, leave matters, attendance matters, employee manuals and other office content. " +
                "Can also be used for updating the knowledge base.";
    }

    @Override
    public String handle(String userId, String userInput, String conversationId) {
        log.info("Knowledge处理器处理请求: userId={}, input={}, conversationId={}",
                userId, userInput, conversationId);

        try {
            // 使用LLM分析用户意图（带对话历史）
            // 知识库场景：使用 userId 作为 memory key（对应 Go 的 ChatId）
            String intentJson = analyzeIntent(userInput, userId);
            JsonNode intent = objectMapper.readTree(intentJson);

            String action = intent.path("action").asText();
            JsonNode params = intent.path("parameters");

            log.info("识别的操作: action={}, params={}", action, params);

            return switch (action) {
                case "query", "search", "ask" -> handleKnowledgeRetrieval(userInput);
                case "update", "upload" -> handleKnowledgeUpdate(params);
                case "clear", "reset" -> handleKnowledgeClear();
                default -> "抱歉,我不确定您想对知识库进行什么操作。您可以问知识库问题,或者上传PDF文件更新知识库。";
            };

        } catch (Exception e) {
            log.error("Knowledge处理失败: userId={}, input={}", userId, userInput, e);
            return "抱歉,处理知识库请求时发生错误: " + e.getMessage();
        }
    }

    /**
     * 使用LLM分析用户意图（带对话历史）
     *
     * @param userInput 用户输入
     * @param userId 用户ID（对应 Go 的 ChatId，用于获取该用户的对话历史）
     */
    private String analyzeIntent(String userInput, String userId) throws Exception {
        // 获取该用户的最近对话历史（从 AIService 的 memory 中获取）
        String chatHistory = getChatHistoryFromMemory(userId, 10);

        String prompt = String.format("""
                分析以下用户输入，判断是知识库查询还是知识库更新。

                对话历史:
                %s

                当前用户输入: %s

                请返回JSON格式:
                {
                  "action": "query|search|ask|update|upload|clear|reset",
                  "parameters": {
                    "query": "查询问题(仅query/search/ask需要)",
                    "filePath": "PDF文件路径(仅update/upload需要，从对话历史中提取)"
                  }
                }

                规则:
                - 如果用户问问题(如"请假流程是什么"、"考勤制度"、"员工手册"),action为"query"
                - 如果用户要上传/更新文件,action为"upload"
                - 如果用户要清空/重置/删除知识库,action为"clear"
                - 如果用户提到"根据上传的文件"或"刚上传的文件"，从对话历史中找到最近上传的文件路径
                - 文件路径格式通常是: upload/xxx.pdf 或完整路径
                - 只返回JSON,不要其他文字
                """, chatHistory, userInput);

        return callLLM(prompt);
    }

    /**
     * 从 AIService 的 memory 中获取聊天历史
     * 对应 Go 版本的 memory.LoadMemoryVariables()
     *
     * @param userId 用户ID（memory 的 key）
     * @param limit 限制数量
     */
    private String getChatHistoryFromMemory(String userId, int limit) {
        log.info("getChatHistoryFromMemory: userId={}, limit={}", userId, limit);

        if (userId == null || userId.isEmpty()) {
            log.warn("userId 为空，返回无历史记录");
            return "（无历史记录）";
        }

        try {
            // TODO: 这里需要从 AIService 的 conversationHistory (memory) 中获取
            // 暂时从数据库获取（需要后续优化）
            List<ChatLog> chatLogs = chatLogRepository.findBySendId(userId);

            // 按时间倒序排序，获取最近的 limit 条
            chatLogs.sort((a, b) -> Long.compare(b.getSendTime(), a.getSendTime()));
            if (chatLogs.size() > limit) {
                chatLogs = chatLogs.subList(0, limit);
            }

            log.info("从数据库查询到 {} 条历史记录", chatLogs.size());

            if (chatLogs.isEmpty()) {
                return "（无历史记录）";
            }

            // 构建历史消息文本（从旧到新）
            List<String> messages = new ArrayList<>();
            for (int i = chatLogs.size() - 1; i >= 0; i--) {
                ChatLog log = chatLogs.get(i);
                String role = "AI".equals(log.getSendId()) ? "AI助手" : "用户";
                String msg = String.format("%s: %s", role, log.getMsgContent());
                messages.add(msg);
                this.log.debug("历史消息: {}", msg);
            }

            String history = String.join("\n", messages);
            log.info("对话历史内容: {}", history);
            return history;

        } catch (Exception e) {
            log.warn("获取聊天历史失败: {}", e.getMessage());
            return "（无法获取历史记录）";
        }
    }

    /**
     * 处理知识检索问答
     * 对应Go版本: KnowledgeRetrievalQA.Call
     */
    private String handleKnowledgeRetrieval(String query) {
        try {
            log.info("知识检索: query={}", query);

            // 1. 从向量库检索相关文档
            List<VectorStoreService.StoredDocument> similarDocs =
                    vectorStoreService.searchSimilar(query, 3);

            if (similarDocs.isEmpty()) {
                return "抱歉,知识库中没有找到相关信息。请先上传PDF文档来构建知识库。";
            }

            // 2. 构建上下文
            StringBuilder context = new StringBuilder();
            for (int i = 0; i < similarDocs.size(); i++) {
                context.append(String.format("文档%d:\n%s\n\n", i+1, similarDocs.get(i).getContent()));
            }

            // 3. 使用LLM基于上下文回答问题
            String answer = answerWithContext(query, context.toString());

            return "以下是咨询结果(基于知识库):\n\n" + answer;

        } catch (Exception e) {
            log.error("知识检索失败", e);
            return "知识检索失败: " + e.getMessage();
        }
    }

    /**
     * 基于上下文回答问题
     */
    private String answerWithContext(String query, String context) throws Exception {
        String prompt = String.format("""
                请根据以下上下文回答用户的问题。

                上下文:
                %s

                用户问题: %s

                请直接输出答案,保持中文,不要做总结。如果上下文中没有相关信息,请说"知识库中没有找到相关信息"。
                """, context, query);

        return callLLM(prompt);
    }

    /**
     * 处理知识库更新
     * 对应Go版本: KnowledgeUpdate.Call
     */
    private String handleKnowledgeUpdate(JsonNode params) {
        try {
            String filePath = params.path("filePath").asText();

            if (filePath.isEmpty()) {
                return "请提供PDF文件路径。示例: upload/员工手册.pdf";
            }

            // 转换为绝对路径
            File file = new File(filePath);
            if (!file.isAbsolute()) {
                String workDir = System.getProperty("user.dir");
                filePath = new File(workDir, filePath).getAbsolutePath();
            }

            // 检查文件是否存在
            if (!new File(filePath).exists()) {
                return "文件不存在: " + filePath;
            }

            log.info("开始处理PDF文件: {}", filePath);

            // 1. 处理PDF文件
            List<PDFProcessor.DocumentChunk> chunks =
                    pdfProcessor.loadAndSplitPDF(filePath, 500, 50);

            log.info("PDF分块完成，共 {} 个块", chunks.size());

            // 2. 添加到向量库
            vectorStoreService.addDocuments(chunks);

            return String.format("知识库更新成功!\n文件: %s\n文档块数: %d\n当前知识库大小: %d",
                    filePath, chunks.size(), vectorStoreService.size());

        } catch (Exception e) {
            log.error("知识库更新失败", e);
            return "知识库更新失败: " + e.getMessage();
        }
    }

    /**
     * 处理清空知识库
     */
    private String handleKnowledgeClear() {
        try {
            int sizeBefore = vectorStoreService.size();
            vectorStoreService.clear();
            return String.format("知识库已清空!\n清空前文档数: %d\n当前知识库大小: %d",
                    sizeBefore, vectorStoreService.size());
        } catch (Exception e) {
            log.error("清空知识库失败", e);
            return "清空知识库失败: " + e.getMessage();
        }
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
}
