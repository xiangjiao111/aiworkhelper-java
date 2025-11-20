/**
 * @author: 公众号：IT杨秀才
 * @doc:后端，AI知识进阶，后端面试场景题大全：https://golangstar.cn/
 */
package com.aiwork.helper.ai.handler.impl;

import com.aiwork.helper.ai.handler.AIHandler;
import com.aiwork.helper.service.AIService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * author:  公众号：IT杨秀才
 * 后端，AI知识进阶，后端面试场景题大全：https://golangstar.cn/
 * 默认AI处理器
 * 对应Go版本: internal/logic/chatinternal/emptyhandle.go DefaultHandler
 *
 * 用于处理通用AI对话,当用户输入不适合其他专用Handler时使用
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DefaultAIHandler implements AIHandler {

    private final AIService aiService;

    @Override
    public String getName() {
        return "default";
    }

    @Override
    public String getDescription() {
        return "suitable for answering general questions and having conversations";
    }

    @Override
    public String handle(String userId, String userInput, String conversationId) {
        log.info("默认处理器处理请求: userId={}, input={}", userId, userInput);

        // 直接调用基础AI服务进行对话
        return aiService.chat(userId, userInput, conversationId);
    }
}
