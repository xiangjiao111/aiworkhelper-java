# 快速启动指南

## 项目现状

✅ **已完成的工作**:
1. 项目基础结构创建完成
2. Maven依赖配置完成(Spring Boot 3.x, MongoDB, Redis, JWT, Spring AI Alibaba)
3. application.yml配置文件完成
4. 主应用类AIWorkHelperApplication创建完成
5. **所有实体类创建完成**:
   - User (用户)
   - Todo (待办事项 + UserTodo + TodoRecord)
   - Approval (审批 + Approver + MakeCard + Leave + GoOut)
   - Department (部门)
   - DepartmentUser (部门用户关联)
   - ChatLog (聊天记录)
6. **所有枚举类创建完成**:
   - TodoStatus (待办状态)
   - ApprovalType (审批类型)
   - ApprovalStatus (审批状态)
   - LeaveType (请假类型)
   - ChatType (聊天类型)
   - WorkCheckType (打卡类型)
   - TimeFormatType (时间格式类型)

## 继续开发步骤

### 第一步: 创建Repository接口

在 `src/main/java/com/aiwork/helper/repository/` 目录下创建以下接口:

```java
// UserRepository.java
package com.aiwork.helper.repository;

import com.aiwork.helper.entity.User;
import org.springframework.data.mongodb.repository.MongoRepository;
import java.util.Optional;

public interface UserRepository extends MongoRepository<User, String> {
    Optional<User> findByName(String name);
    Optional<User> findByIsAdminTrue();
}
```

类似地创建:
- TodoRepository
- ApprovalRepository
- DepartmentRepository
- DepartmentUserRepository
- ChatLogRepository

### 第二步: 实现JWT认证

在 `src/main/java/com/aiwork/helper/security/` 目录下创建:
1. JwtTokenProvider.java - JWT生成和验证
2. JwtAuthenticationFilter.java - JWT过滤器
3. SecurityConfig.java - Spring Security配置

### 第三步: 实现统一响应和异常处理

在 `src/main/java/com/aiwork/helper/common/` 目录下创建:
1. Result.java - 统一响应格式
2. GlobalExceptionHandler.java - 全局异常处理

### 第四步: 实现Service层

在 `src/main/java/com/aiwork/helper/service/` 目录下创建业务逻辑:
1. UserService - 用户管理(登录、注册、CRUD)
2. TodoService - 待办事项管理
3. ApprovalService - 审批流程管理
4. DepartmentService - 部门管理
5. ChatService - 聊天服务

### 第五步: 实现Controller层

在 `src/main/java/com/aiwork/helper/controller/` 目录下创建REST API:
1. UserController - /v1/user/**
2. TodoController - /v1/todo/**
3. ApprovalController - /v1/approval/**
4. DepartmentController - /v1/department/**
5. ChatController - /v1/chat/**
6. FileController - /v1/upload/**

### 第六步: 实现WebSocket

在 `src/main/java/com/aiwork/helper/websocket/` 目录下:
1. WebSocketConfig - WebSocket配置
2. ChatWebSocketHandler - WebSocket处理器
3. WebSocketConnectionManager - 连接管理器

### 第七步: 集成Spring AI Alibaba

在 `src/main/java/com/aiwork/helper/ai/` 目录下:
1. router/ - 智能路由器
2. handler/ - AI处理器(TodoHandler, ApprovalHandler, KnowledgeHandler)
3. tool/ - AI工具
4. memory/ - 多会话记忆管理

## 推荐开发顺序

1. ✅ **基础架构** (已完成)
2. 📝 **Repository接口** (下一步)
3. 📝 **JWT认证**
4. 📝 **统一响应格式**
5. 📝 **用户管理模块** (登录、注册、CRUD)
6. 📝 **待办事项模块**
7. 📝 **审批管理模块**
8. 📝 **部门管理模块**
9. 📝 **WebSocket聊天**
10. 📝 **文件上传**
11. 📝 **AI功能集成**

## 参考Go代码位置

在实现每个功能时,可以参考Go版本的代码:

| Java模块 | Go参考位置 |
|---------|----------|
| Repository | internal/model/*model.go |
| Service | internal/logic/*.go |
| Controller | internal/handler/api/*.go |
| WebSocket | internal/handler/ws/ws.go |
| JWT | pkg/token/*.go + internal/middleware/jwt.go |
| AI Router | pkg/langchain/router/*.go |
| AI Handler | internal/logic/chatinternal/*.go |
| AI Tools | internal/logic/chatinternal/toolx/*.go |

## 使用IDE导入项目

### IntelliJ IDEA
1. 打开IDEA
2. File -> Open
3. 选择 AIWorkHelper-Java 目录
4. 等待Maven下载依赖

### VS Code
1. 安装Java Extension Pack
2. 打开AIWorkHelper-Java目录
3. Maven会自动下载依赖

## 运行前准备

确保以下服务已启动:
- MongoDB (127.0.0.1:27017)
- Redis (127.0.0.1:6379)

## 测试MongoDB连接

可以先实现一个简单的健康检查接口来测试MongoDB连接。

## 需要帮助?

查看Go版本代码,每个功能都有详细的注释和实现逻辑。Java版本需要保持完全一致的功能。
