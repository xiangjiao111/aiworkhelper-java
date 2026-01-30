/**
 * @author: 公众号：IT杨秀才
 * @doc:后端，AI知识进阶，后端面试场景题大全：https://golangstar.cn/
 */
package com.aiwork.helper.ai.config;

import com.aiwork.helper.ai.tools.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * author:  公众号：IT杨秀才
 * 后端，AI知识进阶，后端面试场景题大全：https://golangstar.cn/
 * ChatClient配置类
 * 配置Spring AI的ChatClient并注册所有Tool工具
 */
@Slf4j
@Configuration
public class ChatClientConfig {

    /**
     * 配置ChatClient，注册所有Tool工具
     *
     * @param chatModel Spring AI自动配置的ChatModel
     * @param todoTools 待办工具集
     * @param approvalTools 审批工具集
     * @param knowledgeTools 知识库工具
     * @param timeParserTool 时间解析工具
     * @param userQueryTool 用户查询工具
     * @param chatTools 聊天记录工具
     * @param fileTools 文件记忆工具
     * @return 配置好的ChatClient
     */
    @Bean
    public ChatClient chatClient(
            ChatModel chatModel,
            TodoTools todoTools,
            ApprovalTools approvalTools,
            KnowledgeTools knowledgeTools,
            TimeParserTool timeParserTool,
            UserQueryTool userQueryTool,
            ChatTools chatTools,
            FileTools fileTools
    ) {
        log.info("开始配置ChatClient，注册Tool工具...");

        ChatClient client = ChatClient.builder(chatModel)
                .defaultTools(
                        todoTools,
                        approvalTools,
                        knowledgeTools,
                        timeParserTool,
                        userQueryTool,
                        chatTools,
                        fileTools
                )
                .build();

        log.info("ChatClient配置完成，已注册的Tools: TodoTools, ApprovalTools, KnowledgeTools, TimeParserTool, UserQueryTool, ChatTools, FileTools");

        return client;
    }
}
