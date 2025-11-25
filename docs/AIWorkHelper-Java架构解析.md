# AIWorkHelper-Java 项目架构解析

## 项目概述

AIWorkHelper是一个面向企业办公场景的AI智能助手系统，我们采用Java技术栈重构了原先的Go版本，在保持核心功能不变的同时，充分利用了Spring生态的成熟度和Java在企业级应用中的优势。这个系统不仅提供了传统的待办管理、审批流程等基础功能，更重要的是通过集成阿里云通义千问大模型，实现了自然语言交互的智能化办公体验。

从业务场景来看，我们希望用户能够通过自然语言完成日常办公操作，比如"帮我创建一个明天下午三点的会议待办，执行人是张三"，系统能够理解这句话的意图，提取出时间、执行人等关键信息，然后调用相应的业务逻辑完成操作。这种交互方式大大降低了系统的使用门槛，让AI真正融入到日常办公流程中。

## 技��栈选型

在技术选型上，我们做了一些深思熟虑的决策。核心框架选择了Spring Boot 3.2，这是Spring Boot的最新LTS版本，对Java 21的虚拟线程等新特性有良好支持，虽然当前项目暂未使用这些特性，但为未来的性能优化预留了空间。数据存储方面，我们选择了MongoDB作为主数据库，这是因为办公场景中的数据模型往往比较灵活，比如审批单据可能有多种类型（请假、补卡、外出等），每种类型的字段都不相同，MongoDB的文档型存储模式天然适合这种场景，避免了关系型数据库中需要创建大量关联表或使用EAV模式的复杂性。

AI能力的集成是这个系统的核心。我们使用了Spring AI Alibaba框架，它是Spring官方推出的AI应用开发框架在阿里云的适配版本。相比直接调用HTTP API，Spring AI提供了更高层次的抽象，比如ChatClient、VectorStore等，让我们能够以声明式的方式使用大模型能力。选择通义千问而非GPT，主要考虑到国内的网络环境和数据安全合规性要求，通义千问在中文理解和生成上的表现也完全满足我们的需求。

```mermaid
graph TB
    subgraph "技术栈架构"
        A[Spring Boot 3.2<br/>核心框架] --> B[Spring Web<br/>RESTful API]
        A --> C[Spring WebSocket<br/>实时通信]
        A --> D[Spring Data MongoDB<br/>数据持久化]
        A --> E[Spring Data Redis<br/>缓存/向量存储]
        A --> F[Spring Security<br/>安全认证]
        A --> G[Spring AI Alibaba<br/>AI能力集成]

        G --> H[通义千问 qwen-max<br/>对话模型]
        G --> I[text-embedding-v3<br/>向量化模型]

        B --> J[业务API]
        C --> K[AI聊天]
        D --> L[MongoDB]
        E --> M[Redis]
        F --> N[JWT认证]
    end

    style A fill:#e1f5ff
    style G fill:#fff4e1
    style H fill:#ffe1e1
    style I fill:#ffe1e1
```

## 整体架构设计

### 双服务协同模式

在架构设计上，我们采用了一个有趣的双服务模式。虽然是单体应用，但通过`MultiPortConfig`配置类，我们在一个JVM进程中同时启动了两个HTTP服务器：一个运行在8888端口处理RESTful API请求，另一个运行在9000端口专门处理WebSocket连接。这样做的考虑是什么呢？

首先，HTTP API和WebSocket的生命周期特征完全不同。HTTP是短连接，请求-响应模式，适合处理CRUD这类事务性操作；而WebSocket是长连接，适合AI对话这种需要持续交互的场景。如果混在同一个端口，从网络层面来看，这两类流量的特性不同，分开部署可以在后续做反向代理或负载均衡时有更精细的控制。

其次，从代码组织上，这种分离让职责更清晰。HTTP服务的Controller处理标准的业务操作，WebSocket Handler专注于实时消息的收发和路由。它们共享同一个Spring容器，可以复用Service层和Repository层，既保证了代码复用，又实现了协议层的解耦。

```mermaid
sequenceDiagram
    participant User as 用户客户端
    participant HTTP as HTTP服务<br/>:8888
    participant WS as WebSocket服务<br/>:9000
    participant Service as Service层
    participant Mongo as MongoDB

    Note over HTTP,WS: 双服务共享Spring容器

    User->>HTTP: POST /api/todo/create<br/>创建待办
    HTTP->>Service: todoService.create()
    Service->>Mongo: 保存待办数据
    Mongo-->>Service: 返回ID
    Service-->>HTTP: TodoResponse
    HTTP-->>User: JSON响应

    User->>WS: WebSocket连接
    WS-->>User: 连接成功

    User->>WS: {"msgContent": "帮我查询今天的待办"}
    WS->>Service: aiService.chat()
    Service->>Service: AI路由分析
    Service->>Mongo: 查询待办
    Mongo-->>Service: 待办列表
    Service-->>WS: 流式返回
    WS-->>User: 实时推送响应
```

### 分层架构设计

在代码组织上，我们采用了经典的三层架构，但在每一层的设计上都做了细致的考量。Controller层非常薄，基本上只做参数校验和协议适配，真正的业务逻辑全部下沉到Service层。这样做的好处是，如果未来需要支持gRPC或者其他协议，只需要新增一个Controller层的适配器即可，Service层完全不需要改动。

Service层是业务逻辑的核心，这一层不仅包含了待办、审批这些业务服务，还有一个非常重要的`AIService`。这个服务是连接AI能力和业务逻辑的桥梁，它内部管理了AI路由器和各种AI处理器。当用户通过WebSocket发来一条自然语言消息，`AIService`会调用路由器分析用户意图，然后将请求分发给合适的Handler处理。

Repository层使用Spring Data MongoDB，这一层的设计相对标准化。我们为每个核心实体（User、Todo、Approval等）都定义了Repository接口，Spring Data会自动实现这些接口。对于一些复杂查询，我们也扩展了自定义的查询方法。

```mermaid
graph LR
    subgraph "Controller层<br/>协议适配"
        A1[UserController]
        A2[TodoController]
        A3[ApprovalController]
        A4[ChatController]
        A5[ChatWebSocketHandler]
    end

    subgraph "Service层<br/>业务逻辑"
        B1[UserService]
        B2[TodoService]
        B3[ApprovalService]
        B4[AIService]
        B5[ChatService]
    end

    subgraph "Repository层<br/>数据访问"
        C1[UserRepository]
        C2[TodoRepository]
        C3[ApprovalRepository]
        C4[ChatLogRepository]
    end

    subgraph "Entity层<br/>数据模型"
        D1[User]
        D2[Todo]
        D3[Approval]
        D4[ChatLog]
    end

    A1 --> B1
    A2 --> B2
    A3 --> B3
    A4 --> B4
    A5 --> B5

    B1 --> C1
    B2 --> C2
    B3 --> C3
    B4 --> C2
    B4 --> C3
    B5 --> C4

    C1 --> D1
    C2 --> D2
    C3 --> D3
    C4 --> D4

    style A4 fill:#fff4e1
    style A5 fill:#fff4e1
    style B4 fill:#ffe1e1
```

## AI智能路由机制

### 路由器的设计思路

AI路由是整个系统最核心的设计之一。我们没有采用传统的if-else关键词匹配方式，而是让大模型自己来理解用户意图并做决策。`AIRouter`的工作流程是这样的：首先，它维护了一个Handler注册表，每个Handler都有名称和描述。当一条用户消息进来时，路由器会把所有Handler的描述信息组装成一个Prompt，让大模型分析这条消息最适合由哪个Handler来处理。

这种设计的优势在于灵活性。传统方式下，如果我们要新增一个功能，比如"会议室预约"，需要在代码里添加大量的关键词判断逻辑。而现在，我们只需要实现一个新的`MeetingAIHandler`，在描述中写清楚它适用于什么场景，然后注册到路由器，系统就能自动处理相关请求。大模型会根据语义理解来做匹配，而不是简单的关键词匹配。

```java
// 路由器的核心逻辑
public String route(String userId, String userInput, String conversationId) {
    // 1. 如果没有注册任何Handler，使用默认Handler
    if (handlers.isEmpty()) {
        return defaultHandler.handle(userId, userInput, conversationId);
    }

    // 2. 使用LLM分析用户输入，选择合适的Handler
    String selectedHandler = selectHandler(userInput);

    // 3. 调用选中的Handler处理请求
    if (selectedHandler != null && handlers.containsKey(selectedHandler)) {
        return handlers.get(selectedHandler).handle(userId, userInput, conversationId);
    }

    // 4. 如果没有匹配的Handler，使用默认Handler
    return defaultHandler.handle(userId, userInput, conversationId);
}
```

### Handler处理器的实现

每个Handler都实现了`AIHandler`接口，这个接口定义了三个核心方法：`getName()`返回Handler的名称，`getDescription()`返回功能描述（这个描述会被路由器用来做意图识别），`handle()`是实际的处理逻辑。

以`TodoAIHandler`为例，它的实现思路是这样的：首先用大模型分析用户输入，提取出操作类型（add、find、update、delete）和相关参数（标题、截止时间、执行人等）。大模型的输出是一个结构化的JSON，我们解析这个JSON后，根据操作类型调用相应的Service方法。

这里有一个细节值得注意：时间解析。用户可能会说"明天下午三点"、"下周五"这样的自然语言时间，我们需要把它转换成Unix时间戳。这个转换也是交给大模型来做的，我们在Prompt中提供当前时间戳作为参考，让模型计算出目标时间的时间戳。这比写一堆时间解析的正则表达式要优雅��多，而且支持更灵活的表达方式。

```mermaid
sequenceDiagram
    participant User as 用户
    participant Router as AIRouter
    participant LLM as 通义千问
    participant Handler as TodoAIHandler
    participant Service as TodoService

    User->>Router: "帮我创建明天的会议待办"

    Note over Router: 步骤1：选择Handler
    Router->>LLM: 分析意图<br/>可选: todo/approval/knowledge/chat
    LLM-->>Router: 返回: "todo"

    Note over Router: 步骤2：调用Handler
    Router->>Handler: handle(userId, input, conversationId)

    Note over Handler: 步骤3：提取参数
    Handler->>LLM: 提取操作和参数<br/>当前时间、明天时间戳等
    LLM-->>Handler: {action: "add",<br/>parameters: {<br/>title: "会议待办",<br/>deadlineAt: 1732233600}}

    Note over Handler: 步骤4：执行业务逻辑
    Handler->>Service: create(TodoRequest)
    Service-->>Handler: TodoResponse

    Handler-->>Router: "已成功创建待办..."
    Router-->>User: 返回结果
```

## 核心业务模块详解

### 待办管理的实现

待办管理是一个看似简单，但实际设计时需要考虑很多细节的模块。每个待办不仅有标题、描述、截止时间这些基本信息，还需要支持多执行人、操作记录等功能。在数据模型设计上，我们采用了MongoDB的嵌套文档特性。

`Todo`实体中有两个关键的嵌套数组：`executes`和`records`。`executes`存储执行人列表，每个执行人有自己的完成状态，这样就支持了一个待办分配给多人，每人独立完成的场景。`records`存储操作记录，记录了谁在什么时间对待办做了什么操作，比如"张三于下午3点完成了任务"。

如果用传统的关系型数据库，我们需要创建`todo_user`和`todo_record`两个关联表，查询待办详情时需要做JOIN操作。而在MongoDB中，一次查询就能把待办及其所有关联数据取出来，性能更好，代码也更简洁。

```java
// Todo实体的核心字段
@Document(collection = "todo")
public class Todo {
    @Id
    private String id;
    private String creatorId;          // 创建人
    private String title;              // 标题
    private Long deadlineAt;           // 截止时间
    private String desc;               // 描述
    private List<UserTodo> executes;   // 执行人列表（嵌套文档）
    private List<TodoRecord> records;  // 操作记录（嵌套文档）
    private Integer todoStatus;        // 待办状态
    // ...
}

// 执行人嵌套文档
public class UserTodo {
    private String id;
    private String userId;             // 用户ID
    private Integer todoStatus;        // 该用户的完成状态
}

// 操作记录嵌套文档
public class TodoRecord {
    private String userId;             // 操作人
    private String userName;           // 操作人姓名（冗余字段）
    private String content;            // 操作内容
    private String image;              // 附件图片
    private Long createAt;             // 操作时间
}
```

在Service层的实现中，`TodoServiceImpl`处理了很多业务规则。比如创建待办时，如果用户没有指定执行人，默认就是创建人自己；查询待办列表时，需要判断截止时间，如果已经超时但状态还是"进行中"，要自动标记为"已超时"；删除待办时要检查权限，只有创建人才能删除。

### 审批流程的处理

审批是比待办更复杂的业务场景。一个审批单据包含了申请人、审批人链条、审批类型（请假、补卡、外出等）、审批状态等信息。在数据建模上，`Approval`实体采用了一种灵活的设计：基础字段对所有审批通用，而具体的审批内容则通过可选字段来存储。

比如请假审批，有`leave`字段，存储请假类型、开始时间、结束时间等信息；补卡审批有`makeCard`字段，存储补卡时间、补卡类型等。这些字段都标注了`@Field("xxx")`和可选属性，在MongoDB中，没有值的字段不会存储，这样既节省了空间，又保持了数据模型的清晰。

审批流程的核心是`approvers`数组，它按顺序存储了审批链上的每个节点。`approvalIdx`字段标识当前审批到了哪个节点，`approvalId`是当前审批人的ID。当一个审批人通过时，系统会更新当前节点的状态，然后把`approvalIdx`加1，将`approvalId`更新为下一个审批人的ID。如果所有审批人都通过了，整个审批单据的状态就变为"已通过"。

```mermaid
graph TB
    subgraph "审批流程状态机"
        A[未开始] -->|提交审批| B[处理中]
        B -->|第一级审批通过| C[处理中<br/>approvalIdx++]
        C -->|第二级审批通过| D[处理中<br/>approvalIdx++]
        D -->|最后一级通过| E[通过]
        B -->|任一级拒绝| F[拒绝]
        B -->|申请人撤销| G[撤销]

        style A fill:#e8e8e8
        style B fill:#fff4e1
        style C fill:#fff4e1
        style D fill:#fff4e1
        style E fill:#d4edda
        style F fill:#f8d7da
        style G fill:#e8e8e8
    end
```

### 知识库检索增强(RAG)

知识库功能是AI应用中的一个经典场景。我们的实现思路是这样的：用户上传PDF文档，系统提取文本内容，切分成若干段落（Chunk），对每个段落进行向量化（Embedding），然后存储到Redis的向量索引中。当用户提问时，对问题进行向量化，在向量索引中检索最相关的段落，将这些段落作为上下文拼接到Prompt中，最后调用大模型生成回答。

这个流程看似简单，但有很多细节需要处理。文本切分时要考虑chunk的大小，太小会丢失上下文，太大会超过模型的token限制。我们选择了512个字符作为chunk大小，并且保留100个字符的重叠，避免重要信息被切断。向量化使用阿里云的`text-embedding-v3`模型，这个模型针对中文优化过，效果比通用的embedding模型要好。

检索时，我们不是只取最相关的一个段落，而是取Top 3，这样能提供更全面的上下文。为了避免检索到不相关的内容，我们设置了相似度阈值，只有相似度超过0.7的段落才会被使用。

```java
// 知识库检索的核心逻辑
public String query(String userId, String question, String conversationId) {
    // 1. 对问题进行向量化
    EmbeddingResponse embeddingResponse = embeddingModel.call(
        new EmbeddingRequest(List.of(question), null)
    );
    float[] questionVector = embeddingResponse.getResult().getOutput();

    // 2. 在向量索引中检索相关文档
    SearchRequest searchRequest = SearchRequest.query(new NativeQuery(query))
        .similarityThreshold(0.7)  // 相似度阈值
        .topK(3);                   // 取前3个最相关的
    List<Document> similarDocs = vectorStore.similaritySearch(searchRequest);

    // 3. 构建包含上下文的Prompt
    String context = similarDocs.stream()
        .map(Document::getContent)
        .collect(Collectors.joining("\n\n"));

    String prompt = String.format("""
        基于以下文档内容回答问题：

        文档内容：
        %s

        问题：%s

        请基于文档内容给出准确的回答。如果文档中没有相关信息，请明确说明。
        """, context, question);

    // 4. 调用大模型生成回答
    return chatClient.call(prompt);
}
```

## 数据存储设计

### MongoDB集合设计

在数据库设计上，我们创建了六个核心集合，每个集合对应一个业务实体。`user`集合存储用户基本信息，字段相对简单，有用户名、密码（BCrypt加密）、状态、是否管理员等。`name`字段建立了唯一索引，保证用户名不重复。

`todo`集合的设计体现了MongoDB文档型数据库的优势。`executes`数组存储执行人，每个执行人有自己的`todoStatus`，这样一个待办可以有多个执行人，每人独立完成。`records`数组存储操作记录，记录了每次操作的时间、操作人、操作内容。这种嵌套文档的设计避免了关系型数据库中的JOIN操作，一次查询就能获取待办的完整信息。

`approval`集合是最复杂的，因为它要支持多种审批类型。我们用`type`字段标识审批类型，用`makeCard`、`leave`、`goOut`等可选字段存储不同类型的审批详情。`approvers`数组存储审批链，`approvalIdx`和`approvalId`标识当前审批节点。这种设计既灵活又高效，新增审批类型时只需要添加一个新的可选字段即可。

```mermaid
erDiagram
    USER ||--o{ TODO : "创建"
    USER ||--o{ TODO : "执行"
    USER ||--o{ APPROVAL : "提交"
    USER ||--o{ APPROVAL : "审批"
    USER ||--o{ CHAT_LOG : "发送"
    USER }o--|| DEPARTMENT : "所属"

    USER {
        string id PK
        string name UK "唯一索引"
        string password "BCrypt加密"
        int status "0-正常,1-禁用"
        boolean isAdmin
        long createAt
        long updateAt
    }

    TODO {
        string id PK
        string creatorId FK
        string title
        long deadlineAt
        string desc
        array executes "执行人列表"
        array records "操作记录"
        int todoStatus
        long createAt
        long updateAt
    }

    APPROVAL {
        string id PK
        string userId FK
        string no "审批编号"
        int type "审批类型"
        int status "审批状态"
        array approvers "审批人链"
        int approvalIdx "当前节点"
        object makeCard "补卡详情,可选"
        object leave "请假详情,可选"
        object goOut "外出详情,可选"
        long finishAt
        long createAt
        long updateAt
    }

    DEPARTMENT {
        string id PK
        string name
        string parentId FK "父部门"
        string parentPath "祖先路径"
        int level "层级"
        string leaderId FK
        long count "人数"
        long createAt
        long updateAt
    }

    CHAT_LOG {
        string id PK
        string conversationId "会话ID"
        string sendId FK
        string recvId FK
        int chatType "1-群聊,2-私聊"
        string msgContent
        long sendTime
        long createAt
    }

    DEPARTMENT_USER {
        string id PK
        string userId FK
        string departmentId FK
        long createAt
    }
```

### 嵌套文档 vs 关联表

选择嵌套文档还是关联表，是MongoDB设计中的一个经典问题。我们的判断标准是：如果子文档的数量是可控的（比如一个待办的执行人一般不会超过10个），并且查询时几乎总是需要一起返回，那就用嵌套文档；如果子文档数量不可控（比如聊天记录），或者经常需要独立查询，那就用独立集合。

以部门和用户的关系为例，一个部门可能有几百个用户，如果把用户ID全部嵌套在部门文档里，文档会非常大，而且用户的变动会频繁触发部门文档的更新。所以我们创建了独立的`department_user`集合来存储这个多对多关系。

但对于待办的执行人，一般一个待办最多几个执行人，而且查询待办详情时总是需要知道执行人信息，所以我们选择了嵌套文档。这种设计让查询性能更好（一次查询而不是多次JOIN），代码也更简洁。

### 冗余字段的权衡

在`TodoRecord`中，我们存储了`userName`这个冗余字段。虽然有`userId`可以关联查询用户名，但这样每次展示操作记录时都需要查询用户表。通过冗余用户名，我们用少量的存储空间换取了查询性能的提升。

当然，冗余字段也带来了数据一致性的问题。如果用户改名，历史记录中的用户名不会同步更新。但对于操作记录这种场景，这反而是合理的——记录应该反映操作发生时的状态，而不是当前状态。如果业务上确实需要显示用户的最新名称，可以在展示层做一次实时查询。

## WebSocket实时通信

### 连接管理

WebSocket的连接管理是一个需要仔细处理的问题。在`ChatWebSocketHandler`中，我们维护了两个ConcurrentHashMap：`uidToSession`维护用户ID到WebSocket会话的映射，`sessionToUid`维护反向映射。使用并发安全的Map是因为WebSocket的连接建立、断开、消息接收都可能在不同线程中进行。

当用户连接时，我们从握手阶段获取JWT token，解析出用户ID，然后将这个连接注册到管理器中。如果同一个用户重复连接（比如打开了多个标签页），我们会关闭旧连接，只保留最新的连接。这是一个业务决策，实际场景中也可以选择支持多连接，但需要考虑如何同步多个客户端的状态。

```java
// WebSocket连接管理的核心逻辑
@Override
public void afterConnectionEstablished(WebSocketSession session) {
    // 1. 从会话属性中获取用户ID（握手拦截器中设置）
    String userId = (String) session.getAttributes().get("userId");

    // 2. 检查是否有旧连接，如果有则关闭
    WebSocketSession oldSession = uidToSession.get(userId);
    if (oldSession != null && oldSession.isOpen()) {
        try {
            oldSession.close(CloseStatus.NORMAL);
        } catch (IOException e) {
            log.error("关闭旧连接失败", e);
        }
    }

    // 3. 注册新连接
    uidToSession.put(userId, session);
    sessionToUid.put(session.getId(), userId);

    log.info("WebSocket连接已建立: userId={}", userId);
}
```

### 消息流式响应

AI对话的一个重要特性是流式响应。传统的HTTP请求是等待完整结果后一次性返回，但大模型生成内容可能需要几秒甚至更长时间，这期间用户只能等待。流式响应让模型每生成一小段文本就立即推送给用户，用户可以实时看到内容"打字"般出现，体验更好。

在实现上，我们使用Spring AI的流式API。当调用`chatClient.stream()`时，它返回一个`Flux<String>`，这是Spring Reactor的响应式流。我们订阅这个流，每收到一段文本就通过WebSocket的`sendMessage`方法推送给客户端。为了避免发送过于频繁，我们可以做一些优化，比如累积到一定字符数或一定时间间隔再发送。

```mermaid
sequenceDiagram
    participant Client as 前端客户端
    participant WS as WebSocketHandler
    participant AI as AIService
    participant LLM as 通义千问

    Client->>WS: 建立WebSocket连接
    WS-->>Client: 连接成功

    Client->>WS: {msgContent: "帮我查询待办"}
    WS->>AI: chat(userId, content)
    AI->>LLM: stream(prompt)

    Note over LLM: 开始流式生成

    loop 流式返回
        LLM-->>AI: chunk1: "您"
        AI-->>WS: chunk1
        WS-->>Client: 推送: "您"

        LLM-->>AI: chunk2: "有3个"
        AI-->>WS: chunk2
        WS-->>Client: 推送: "有3个"

        LLM-->>AI: chunk3: "待办..."
        AI-->>WS: chunk3
        WS-->>Client: 推送: "待办..."
    end

    Note over Client: 实时看到内容"打字"效果
```

## 安全认证机制

### JWT Token的实现

我们使用JWT（JSON Web Token）来实现无状态的身份认证。用户登录成功后，系统生成一个JWT token返回给客户端，客户端在后续请求的Header中携带这个token。服务端验证token的签名和过期时间，从token中提取出用户ID，就完成了身份认证。

JWT的优势是无状态，服务端不需要存储session，便于水平扩展。我们设置的过期时间是100天，这对于办公系统来说是合理的——用户不需要频繁登录，但也不是永久有效，保证了一定的安全性。Token的密钥配置在`application.yml`中，长度至少256位，符合JWT的安全要求。

在`JwtUtils`工具类中，我们封装了token的生成和解析逻辑。生成token时，我们把用户ID和用户名放入Claims中，这样验证token时就能直接获取用户信息，不需要再查数据库。为了安全，密码绝对不会放入token中。

### Spring Security集成

Spring Security提供了一套完整的认证授权框架，但它的默认行为是基于session的，需要做一些配置才能适配JWT。我们创建了`JwtAuthenticationFilter`，这是一个在Spring Security过滤链中的自定义过滤器，在每个请求到达Controller之前先验证JWT token。

如果token有效，我们创建一个`UsernamePasswordAuthenticationToken`对象，代表当前认证的用户，然后设置到SecurityContext中。后续在Controller或Service中，可以通过`SecurityUtils.getCurrentUserId()`方便地获取当前登录用户的ID，而不需要在方法参数中传递。

对于一些公开接口（比如登录、注册），我们在Security配置中设置为permitAll，不需要认证。WebSocket的认证稍微特殊一点，因为WebSocket协议的限制，无法在HTTP Header中传递token，我们选择在WebSocket的URL中通过查询参数传递token，在握手阶段验证。

```java
// JWT认证过滤器的核心逻辑
@Override
protected void doFilterInternal(HttpServletRequest request,
                                HttpServletResponse response,
                                FilterChain chain) {
    // 1. 从Header中获取token
    String token = request.getHeader("Authorization");
    if (token != null && token.startsWith("Bearer ")) {
        token = token.substring(7);

        try {
            // 2. 验证并解析token
            Claims claims = jwtUtils.parseToken(token);
            String userId = claims.getSubject();
            String username = claims.get("username", String.class);

            // 3. 创建认证对象并设置到SecurityContext
            UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(userId, null, authorities);
            SecurityContextHolder.getContext().setAuthentication(authentication);

        } catch (Exception e) {
            log.error("Token验证失败", e);
        }
    }

    // 4. 继续过滤链
    chain.doFilter(request, response);
}
```

## 项目目录结构

我们的项目采用了清晰的包结构组织，每个包都有明确的职责。`com.aiwork.helper`是根包，下面按功能划分子包：

```
com.aiwork.helper/
├── ai/                          # AI核心模块
│   ├── config/                  # AI相关配置
│   ├── handler/                 # AI处理器接口
│   │   └── impl/                # 处理器实现（Todo、Approval、Knowledge等）
│   ├── knowledge/               # 知识库RAG实现
│   └── router/                  # AI路由器
├── config/                      # Spring配置类
│   ├── AIConfig.java            # AI配置
│   ├── WebSocketConfig.java    # WebSocket配置
│   ├── MultiPortConfig.java    # 双端口配置
│   └── ...
├── controller/                  # REST API控制器
│   ├── UserController.java
│   ├── TodoController.java
│   ├── ApprovalController.java
│   └── ...
├── dto/                         # 数据传输对象
│   ├── request/                 # 请求DTO
│   ├── response/                # 响应DTO
│   └── websocket/               # WebSocket消息DTO
├── entity/                      # 数据库实体
│   ├── User.java
│   ├── Todo.java
│   ├── Approval.java
│   ├── embedded/                # 嵌套文档
│   └── enums/                   # 枚举类型
├── exception/                   # 异常定义
├── repository/                  # MongoDB Repository
├── security/                    # 安全相关
│   ├── JwtUtils.java
│   ├── JwtAuthenticationFilter.java
│   └── SecurityUtils.java
├── service/                     # 业务服务接口
│   └── impl/                    # 服务实现
├── util/                        # 工具类
├── websocket/                   # WebSocket处理器
│   ├── ChatWebSocketHandler.java
│   └── WebSocketHandshakeInterceptor.java
└── AIWorkHelperApplication.java # 启动类
```

这种结构的优点是各层职责清晰，新人可以很快理解代码组织。AI相关的代码都在`ai`包下，业务逻辑在`service`包下，Web层在`controller`包下，每个包都可以独立开发和测试。

## 关键技术点解析

### Spring Boot自动配置的运用

Spring Boot的自动配置极大简化了项目搭建。我们只需要在`pom.xml`中引入`spring-boot-starter-data-mongodb`，Spring Boot就会自动配置MongoDB的连接、Template等Bean。通过`application.yml`中的配置项，可以控制这些自动配置的行为。

对于一些需要定制的场景，我们创建了自己的`@Configuration`类。比如`AIConfig`，虽然Spring AI Alibaba有自动配置，但我们想在启动时打印配置信息，所以创建了一个Bean来做这件事。`WebSocketConfig`注册了WebSocket的Handler和拦截器，这些是自动配置覆盖不到的，需要手动配置。

### 异步处理与响应式编程

在知识库检索场景中，我们使用了Spring的`@Async`注解来处理PDF文件的上传和向量化。这个过程比较耗时（大文件可能需要几秒钟），如果同步处理会阻塞HTTP线程。通过`@Async`，文件上传接口立即返回，告诉用户"正在处理"，实际的向量化工作在后台线程中进行。

对于AI的流式响应，我们使用了Spring Reactor的响应式编程模型。`Flux<String>`代表一个异步的、多值的流，订阅这个流后，每当有新数据产生，我们注册的回调函数就会被调用。这种模型天然适合处理流式数据，代码也很优雅。

### 数据校验与异常处理

我们使用Spring Validation来做请求参数的校验。在DTO类上使用`@NotBlank`、`@NotNull`、`@Min`等注解，Spring会在数据绑定时自动验证，如果验证失败，抛出`MethodArgumentNotValidException`。我们创建了全局异常处理器`GlobalExceptionHandler`，捕获这个异常并转换成友好的错误响应返回给客户端。

对于���务异常，我们定义了`BusinessException`，在Service层检测到业务错误时抛出。比如创建待办时指定的执行人不存在，查询待办时ID不存在等。全局异常处理器也会捕获这个异常，提取错误消息返回给客户端。这种统一的异常处理机制让Controller层非常简洁，不需要到处写try-catch。

## 系统扩展性考量

### 水平扩展的可能性

虽然当前是单体应用，但架构设计上为水平扩展留了余地。JWT认证是无状态的，这意味着可以很容易地在前面加一个负载均衡器，将请求分发到多个实例。每个实例都是独立的，不依赖共享的session存储。

WebSocket的扩展稍微复杂一点。因为WebSocket是长连接，用户的连接可能落在不同的实例上，如果要实现跨实例的消息推送，需要引入消息队列（比如Redis Pub/Sub或RabbitMQ）。实例A收到消息后，不是直接推送给用户，而是发布到消息队列，所有实例订阅这个队列，由持有目标用户连接的实例负责推送。

### 微服务化的演进路径

如果未来业务复杂度增加，需要拆分成微服务，我们的分层架构为这种演进提供了清晰的路径。可以按业务领域拆分，比如用户服务、待办服务、审批服务、AI服务等。每个服务有自己的数据库，通过API相互调用。

AI路由器可以独立成一个服务，各业务服务注册自己的Handler到路由器。这样AI能力就成了一个平台级的服务，支撑所有业务服务的智能化需求。知识库也可以独立出来，作为一个通用的RAG服务，不同业务领域可以建立自己的知识库索引。

## 总结

AIWorkHelper-Java的架构设计体现了对企业级应用开发的深入理解。我们没有盲目追求复杂的微服务架构，而是从实际业务需求出发，选择了成熟稳定的技术栈，构建了一个清晰、可维护、可扩展的系统。

核心的创新点在于AI路由机制，它让自然语言交互真正融入了业务流程，而不是简单地提供一个聊天机器人。通过让大模型理解用户意图、提取参数、选择合适的处理器，我们实现了一个灵活的AI能力编排框架，这个框架可以很容易地扩展支持新的业务场景。

在数据存储上，MongoDB的文档模型让我们能够以更接近业务模型的方式组织数据，嵌套文档减少了查询复杂度，提升了性能。JWT的无状态认证和WebSocket的实时通信，为系统的扩展性和用户体验都打下了良好基础。

这个项目的架构不是一成不变的，随着业务的发展和技术的演进，会持续优化和调整。但清晰的分层、明确的职责划分、对扩展性的考虑，这些架构设计的基本原则会一直保持。
