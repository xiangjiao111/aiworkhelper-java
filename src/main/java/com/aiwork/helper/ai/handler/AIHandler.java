/**
 * @author: 公众号：IT杨秀才
 * @doc:后端，AI知识进阶，后端面试场景题大全：https://golangstar.cn/
 */
package com.aiwork.helper.ai.handler;

/**
 * author:  公众号：IT杨秀才
 * 后端，AI知识进阶，后端面试场景题大全：https://golangstar.cn/
 * AI处理器接口
 * 对应Go版本: pkg/langchain/router/handler.go Handler接口
 *
 * 定义了AI处理器的基本规范,每个Handler负责处理特定类型的用户请求
 */
public interface AIHandler {

    /**
     * 获取处理器名称
     * 用于路由识别和日志记录
     *
     * @return 处理器名称(如"todo", "approval", "default")
     */
    String getName();

    /**
     * 获取处理器描述
     * 用于AI理解该处理器适合处理什么类型的请求
     *
     * @return 处理器描述
     */
    String getDescription();

    /**
     * 处理用户请求
     *
     * @param userId 用户ID
     * @param userInput 用户输入
     * @param conversationId 会话ID
     * @return 处理结果
     */
    String handle(String userId, String userInput, String conversationId);
}
