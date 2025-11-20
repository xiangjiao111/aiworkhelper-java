/**
 * @author: 公众号：IT杨秀才
 * @doc:后端，AI知识进阶，后端面试场景题大全：https://golangstar.cn/
 */
package com.aiwork.helper.ai.config;

import com.aiwork.helper.ai.handler.impl.ApprovalAIHandler;
import com.aiwork.helper.ai.handler.impl.DefaultAIHandler;
import com.aiwork.helper.ai.handler.impl.KnowledgeAIHandler;
import com.aiwork.helper.ai.handler.impl.TodoAIHandler;
import com.aiwork.helper.ai.router.AIRouter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * author:  公众号：IT杨秀才
 * 后端，AI知识进阶，后端面试场景题大全：https://golangstar.cn/
 * AI路由器配置类
 * 负责初始化Router并注册所有Handler
 * 对应Go版本: internal/logic/chat.go NewChat方法中的路由器初始化逻辑
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class RouterConfig {

    private final AIRouter aiRouter;
    private final DefaultAIHandler defaultAIHandler;
    private final TodoAIHandler todoAIHandler;
    private final ApprovalAIHandler approvalAIHandler;
    private final KnowledgeAIHandler knowledgeAIHandler;

    /**
     * 初始化Router配置
     * 注册所有Handler并设置默认Handler
     */
    @Bean
    public String initializeRouter() {
        log.info("开始初始化AI路由器");

        // 注册Todo处理器
        aiRouter.registerHandler(todoAIHandler);

        // 注册Approval处理器
        aiRouter.registerHandler(approvalAIHandler);

        // 注册Knowledge处理器
        aiRouter.registerHandler(knowledgeAIHandler);

        // 设置默认Handler(必须最后设置)
        aiRouter.setDefaultHandler(defaultAIHandler);

        log.info("AI路由器初始化完成,已注册Handler: {}", aiRouter.getRegisteredHandlers());
        return "AI路由器配置完成";
    }
}
