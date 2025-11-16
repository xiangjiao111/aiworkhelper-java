# AIWorkHelper-Java

AI智能办公助手系统 - Java版本 (基于 Spring Boot 3.x + Spring AI Alibaba)

## 项目简介

这是Go版本AIWorkHelper的Java重写版本,使用Spring Boot 3.x框架和Spring AI Alibaba进行开发,提供完全一致的功能。

## 技术栈

- **Java**: 21
- **框架**: Spring Boot 3.2.0
- **数据库**: MongoDB
- **缓存**: Redis
- **认证**: JWT (JSON Web Token)
- **AI集成**: Spring AI Alibaba (阿里云通义千问 DashScope)
- **WebSocket**: Spring WebSocket
- **构建工具**: Maven

## 核心功能模块

### 1. 用户管理
- 用户注册、登录
- 用户CRUD操作
- 密码修改
- JWT认证和授权

### 2. 待办事项管理
- 创建、查询、编辑、删除待办
- 待办完成状态管理
- 多执行人分配
- 操作记录跟踪

### 3. 审批流程管理
- 支持多种审批类型(请假、补卡、外出、报销等)
- 多级审批流程
- 审批状态追踪
- 抄送功能

### 4. 部门组织管理
- 部门树形结构管理
- 部门负责人设置
- 部门用户关联

### 5. WebSocket实时聊天
- 群聊功能
- 私聊功能
- 连接管理
- 消息广播和单播

### 6. AI智能助手
- **智能路由**: 自动识别用户意图,路由到不同的处理器
- **Todo助手**: AI驱动的待办事项管理
- **Approval助手**: AI驱动的审批流程处理
- **知识库**: 支持PDF文档解析、检索和更新
- **多会话记忆**: 支持多用户独立的对话历史管理

### 7. 文件上传
- 文件上传功能
- PDF文档解析(知识库)

## 项目结构

```
AIWorkHelper-Java/
├── src/
│   ├��─ main/
│   │   ├── java/com/aiwork/helper/
│   │   │   ├── AIWorkHelperApplication.java    # 主应用类
│   │   │   ├── config/                          # 配置类
│   │   │   │   ├── MongoConfig.java
│   │   │   │   ├── RedisConfig.java
│   │   │   │   ├── WebSocketConfig.java
│   │   │   │   └── SecurityConfig.java
│   │   │   ├── entity/                          # 实体类
│   │   │   │   ├── User.java
│   │   │   │   ├── Todo.java
│   │   │   │   ├── Approval.java
│   │   │   │   ├── Department.java
│   │   │   │   ├── DepartmentUser.java
│   │   │   │   ├── ChatLog.java
│   │   │   │   ├── enums/                       # 枚举类
│   │   │   │   │   ├── TodoStatus.java
│   │   │   │   │   ├── ApprovalType.java
│   │   │   │   │   ├── ApprovalStatus.java
│   │   │   │   │   ├── LeaveType.java
│   │   │   │   │   ├── ChatType.java
│   │   │   │   │   ├── WorkCheckType.java
│   │   │   │   │   └── TimeFormatType.java
│   │   │   │   └── embedded/                    # 嵌入文档
│   │   │   │       ├── UserTodo.java
│   │   │   │       ├── TodoRecord.java
│   │   │   │       ├── Approver.java
│   │   │   │       ├── MakeCard.java
│   │   │   │       ├── Leave.java
│   │   │   │       └── GoOut.java
│   │   │   ├── repository/                      # 数据访问层
│   │   │   │   ├── UserRepository.java
│   │   │   │   ├── TodoRepository.java
│   │   │   │   ├── ApprovalRepository.java
│   │   │   │   ├── DepartmentRepository.java
│   │   │   │   ├── DepartmentUserRepository.java
│   │   │   │   └── ChatLogRepository.java
│   │   │   ├── service/                         # 业务逻辑层
│   │   │   │   ├── UserService.java
│   │   │   │   ├── TodoService.java
│   │   │   │   ├── ApprovalService.java
│   │   │   │   ├── DepartmentService.java
│   │   │   │   ├── ChatService.java
│   │   │   │   └── FileService.java
│   │   │   ├── controller/                      # 控制器层
│   │   │   │   ├── UserController.java
│   │   │   │   ├── TodoController.java
│   │   │   │   ├── ApprovalController.java
│   │   │   │   ├── DepartmentController.java
│   │   │   │   ├── ChatController.java
│   │   │   │   └── FileController.java
│   │   │   ├── websocket/                       # WebSocket处理器
│   │   │   │   └── ChatWebSocketHandler.java
│   │   │   ├── security/                        # 安全相关
│   │   │   │   ├── JwtTokenProvider.java
│   │   │   │   ├── JwtAuthenticationFilter.java
│   │   │   │   └── CustomUserDetailsService.java
│   │   │   ├── ai/                              # AI相关
│   │   │   │   ├── router/                      # 智能路由器
│   │   │   │   │   └── AIRouter.java
│   │   │   │   ├── handler/                     # AI处理器
│   │   │   │   │   ├── BaseHandler.java
│   │   │   │   │   ├── TodoHandler.java
│   │   │   │   │   ├── ApprovalHandler.java
│   │   │   │   │   ├── KnowledgeHandler.java
│   │   │   │   │   └── DefaultHandler.java
│   │   │   │   ├── tool/                        # AI工具
│   │   │   │   │   ├── TodoAddTool.java
│   │   │   │   │   ├── TodoFindTool.java
│   │   │   │   │   ├── ApprovalAddTool.java
│   │   │   │   │   ├── ApprovalFindTool.java
│   │   │   │   │   ├── KnowledgeUpdateTool.java
│   │   │   │   │   ├── KnowledgeRetrievalTool.java
│   │   │   │   │   ├── UserListTool.java
│   │   │   │   │   └── TimeParserTool.java
│   │   │   │   └── memory/                      # 记忆管理
│   │   │   │       └── MultiSessionMemory.java
│   │   │   ├── dto/                             # 数据传输对象
│   │   │   │   ├── request/
│   │   │   │   └── response/
│   │   │   ├── exception/                       # 异常处理
│   │   │   │   ├── GlobalExceptionHandler.java
│   │   │   │   └── BusinessException.java
│   │   │   └── util/                            # 工具类
│   │   │       ├── TimeUtil.java
│   │   │       ├── HashUtil.java
│   │   │       └── PDFProcessor.java
│   │   └── resources/
│   │       ├── application.yml                   # 配置文件
│   │       └── logback-spring.xml               # 日志配置
│   └── test/                                     # 测试代码
└── pom.xml                                       # Maven配置文件
```

## 已完成的工作

✅ 项目基础结构创建
✅ Maven依赖配置(Spring Boot, MongoDB, Redis, JWT, Spring AI Alibaba)
✅ application.yml配置文件
✅ 所有实体类(User, Todo, Approval, Department, DepartmentUser, ChatLog)
✅ 所有枚举类(TodoStatus, ApprovalType, ApprovalStatus, LeaveType, ChatType等)
✅ 所有嵌入文档类(UserTodo, TodoRecord, Approver, MakeCard, Leave, GoOut)

## 待完成的工作

### 下一步任务

1. **创建Repository接口**
   - UserRepository
   - TodoRepository
   - ApprovalRepository
   - DepartmentRepository
   - DepartmentUserRepository
   - ChatLogRepository

2. **实现JWT认证和授权**
   - JwtTokenProvider
   - JwtAuthenticationFilter
   - SecurityConfig

3. **实现Service层**
   - UserService (登录、注册、CRUD、密码修改)
   - TodoService (完整CRUD、状态管理)
   - ApprovalService (审批流程、状态更新)
   - DepartmentService (部门管理)
   - ChatService (聊天消息处理)
   - FileService (文件上传、PDF处理)

4. **实现Controller层**
   - UserController (/v1/user)
   - TodoController (/v1/todo)
   - ApprovalController (/v1/approval)
   - DepartmentController (/v1/department)
   - ChatController (/v1/chat)
   - FileController (/v1/upload)

5. **实现WebSocket聊天服务器**
   - ChatWebSocketHandler
   - 连接管理
   - 私聊和群聊逻辑

6. **集成Spring AI Alibaba**
   - 配置DashScope客户端
   - 实现智能路由器(AIRouter)
   - 实现AI处理器(TodoHandler, ApprovalHandler, KnowledgeHandler)
   - 实现AI工具(TodoAdd, TodoFind, ApprovalAdd等)
   - 实现多会话记忆管理

7. **实现知识库功能**
   - PDF文档解析
   - 向量存储
   - 检索和更新

8. **统一异常处理和响应格式**
   - GlobalExceptionHandler
   - 统一响应Result类

9. **编写README和部署文档**

## 配置说明

### application.yml 主要配置

```yaml
# 服务器配置
server:
  port: 8888

# WebSocket配置
websocket:
  server:
    port: 9000
    path: /ws

# MongoDB配置
spring:
  data:
    mongodb:
      host: 127.0.0.1
      port: 27017
      database: aiworkhelper

# JWT配置
jwt:
  secret: kuangbiao.camps
  expire: 8640000  # 100天

# 阿里云DashScope配置
spring:
  ai:
    dashscope:
      api-key: sk-45e155e83f524602b19b7c67e45512d9
      chat:
        options:
          model: qwen-max
```

## 运行说明

### 前置条件

1. Java 21
2. Maven 3.6+
3. MongoDB 5.0+
4. Redis 6.0+

### 启动步���

1. 确保MongoDB和Redis已启动
2. 配置application.yml中的相关参数
3. 运行主类AIWorkHelperApplication

```bash
mvn spring-boot:run
```

### 访问地址

- HTTP API: http://localhost:8888
- WebSocket: ws://localhost:9000/ws

## 与Go版本的对应关系

| Go版本 | Java版本 |
|--------|----------|
| main.go | AIWorkHelperApplication.java |
| internal/model/ | entity/ |
| internal/svc/ | config/ + service/ |
| internal/logic/ | service/ |
| internal/handler/ | controller/ + websocket/ |
| pkg/langchain/router/ | ai/router/ |
| pkg/langchain/memoryx/ | ai/memory/ |
| internal/logic/chatinternal/toolx/ | ai/tool/ |

## 开发建议

1. **按模块顺序开发**: 建议按照 Repository -> Service -> Controller 的顺序开发
2. **先完成基础功能**: 先实现用户管理、JWT认证等基础功能
3. **再实现业务功能**: 然后实现Todo、Approval等业务模块
4. **最后集成AI**: 最后集成Spring AI和智能路由功能
5. **编写单元测试**: 为每个Service编写对应的单元测试

## 贡献指南

欢迎提交Issue和Pull Request!

## 许可证

MIT License
