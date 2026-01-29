# AIWorkHelper-Java 聊天服务方案设计实现

## 引言

在AIWorkHelper的Java重构版本中，聊天服务承担着双重角色：它既是用户之间沟通交流的桥梁，也是AI智能助手与用户互动的主要渠道。不同于传统的聊天系统，我们的设计需要兼顾实时通信的性能要求和AI交互的复杂性，这在架构设计上带来了独特的挑战。

从技术选型来看，我们采用了WebSocket作为通信协议。相比轮询或长轮询，WebSocket提供了真正的全双工通信能力，服务器可以主动向客户端推送消息，这对于聊天场景是必不可少的。Spring框架对WebSocket提供了良好的支持，通过`spring-boot-starter-websocket`我们可以快速搭建起WebSocket服务，而无需从底层协议开始实现。

在聊天服务的设计上，我们遵循了职责分离的原则。WebSocket层专注于连接管理和消息的收发，具体的业务逻辑（如AI对话、消息存储）下沉到Service层。这种分层不仅让代码更清晰，也为未来的扩展留下了空间——比如将来可以很容易地引入消息队列来实现跨服务器的消息分发，或者将AI处理独立成一个微服务。

```mermaid
graph TB
    A[Web客户端]
    B[ChatWebSocketHandler<br/>连接管理器]
    C[WebSocketHandshakeInterceptor<br/>握手认证]
    D[JwtTokenProvider<br/>Token验证]
    E{消息类型判断}
    F[handleGroupChat<br/>群聊处理]
    G[handlePrivateChat<br/>私聊处理]
    H[ChatService<br/>聊天服务]
    I[(MongoDB<br/>chat_log集合)]
    J[AIRouter<br/>智能路由]
    K[TodoAIHandler]
    L[ApprovalAIHandler]
    M[DefaultAIHandler]
    N[TodoService]
    O[ApprovalService]
    P[AIService<br/>通义千问]
    Q[ConcurrentHashMap<br/>双向映射表]

    A -->|1. WebSocket连接| B
    B -->|2. 握手阶段认证| C
    C -->|3. JWT验证| D
    D -->|4. 验证通过| B
    B -->|5. 消息接收| E
    E -->|chatType=1群聊| F
    E -->|chatType=2私聊| G
    F --> H
    G --> H
    H -->|持久化| I
    H -->|AI交互| J
    J --> K
    J --> L
    J --> M
    K --> N
    L --> O
    M --> P
    B -.->|连接管理| Q

    style B fill:#ffe1e1
    style J fill:#fff4e1
    style P fill:#e1f5ff
```

## WebSocket连接管理机制

### 连接建立与握手认证

WebSocket连接的建立遵循标准的HTTP升级流程，但在握手阶段我们加入了JWT认证。客户端在建立WebSocket连接时，需要通过两种方式之一传递Token：一是通过自定义的`websocket`请求头，二是通过URL查询参数`token`。选择支持两种方式的原因是考虑到不同浏览器和WebSocket客户端库对自定义请求头的支持程度不同，URL参数作为备选方案能够保证兼容性。

握手拦截器`WebSocketHandshakeInterceptor`在`beforeHandshake`方法中执行认证逻辑。它首先尝试从请求头获取Token，如果获取不到再尝试从URL参数获取。Token的验证复用了HTTP API认证的`JwtTokenProvider`，这保证了认证逻辑的一致性——无论是REST调用还是WebSocket连接，都使用相同的Token标准和验证流程。

验证通过后，拦截器将用户ID存储到WebSocket会话的attributes中。这个attributes是一个Map结构，会在整个WebSocket连接的生命周期内有效。后续在处理每条消息时，我们可以从attributes中获取用户ID，而不需要在每条消息中都携带认证信息，既提高了效率也降低了被篡改的风险。

值得注意的是，握手失败时连接会被直接拒绝，客户端收到的是HTTP 403状态码。我们在日志中详细记录了拒绝原因（Token缺失或无效），方便排查问题。生产环境中，建议在客户端实现重连机制，当连接失败时能够自动重新获取Token并尝试重连。

```java
public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Map<String, Object> attributes) {
    // 优先从请求头获取Token
    String token = servletRequest.getHeader("websocket");

    // 备选方案：从URL参数获取
    if (token == null || token.isEmpty()) {
        token = servletRequest.getParameter("token");
    }

    // 验证Token并提取用户ID
    if (!jwtTokenProvider.validateToken(token)) {
        return false;  // 拒绝握手
    }

    String userId = jwtTokenProvider.getUserIdFromToken(token);
    attributes.put("userId", userId);  // 存储到会话属性

    return true;  // 允许握手
}
```

### 双向映射的连接管理

在连接建立成功后，`ChatWebSocketHandler`会将这个连接注册到连接管理器。我们使用了两个`ConcurrentHashMap`来维护双向映射关系：`uidToSession`记录用户ID到WebSocket会话���映射，`sessionToUid`记录反向映射。

这种双向映射的设计虽然看似冗余，但在实际应用中带来了显著的性能提升。当需要向某个用户推送消息时（比如他收到了一条私信），我们可以通过`uidToSession`在O(1)时间内找到对应的WebSocket连接；当连接断开需要清理时，我们可以通过`sessionToUid`快速找到该连接对应的用户ID，然后同时清理两个映射表。如果只维护一个映射，就需要遍历整个Map来查找，时间复杂度会上升到O(n)。

���用`ConcurrentHashMap`而非普通的`HashMap`加锁，是因为WebSocket消息的处理是并发的。每个连接的消息处理运行在独立的线程中，多个用户同时发送消息时会并发访问这个Map。`ConcurrentHashMap`通过分段锁机制，在保证线程安全的同时提供了更好的并发性能，读操作甚至不需要加锁。

```mermaid
sequenceDiagram
    participant Client as 客户端
    participant Interceptor as HandshakeInterceptor
    participant Handler as ChatWebSocketHandler
    participant Maps as 双向映射表

    Client->>Interceptor: WebSocket握手请求(携带JWT Token)
    Interceptor->>Interceptor: 验证Token

    alt Token有效
        Interceptor->>Interceptor: 提取userId存储到attributes
        Interceptor-->>Handler: 握手成功，传递session

        Handler->>Handler: afterConnectionEstablished
        Handler->>Handler: 从attributes获取userId

        Handler->>Maps: 检查是否已有连接

        alt 存在旧连接
            Maps-->>Handler: 返回旧session
            Handler->>Handler: 关闭旧session(单点登录)
        end

        Handler->>Maps: uidToSession.put
        Handler->>Maps: sessionToUid.put

        Handler-->>Client: 连接建立成功
    else Token无效
        Interceptor-->>Client: 403 Forbidden
    end
```

### 单点登录的实现

在`addConnection`方法中，我们实现了单点登录策略。当检测到用户已经有一个WebSocket连接时，会先关闭旧连接，然后再建立新连接。这种"挤下线"机制在办公场景中是很有必要的——防止账号共享，同时避免一个用户的消息被推送到多个设备导致消息状态混乱。

这个设计决策也是经过权衡的。多设备同时登录虽然提供了更好的灵活性，但会显著增加系统复杂度。消息需要推送到所有设备，消息已读状态需要在设备间同步，这些都需要额外的逻辑。对于当前的办公助手场景，单点登录足以满足需求，用户通常也只会在一个设备上工作。未来如果确实需要支持多设备，可以将`uidToSession`的值类型从单个Session改为Session列表，但这需要重新设计消息状态同步机制。

关闭旧连接时我们使用了`CloseStatus.NORMAL`，这会向客户端发送一个正常关闭帧。规范的WebSocket客户端收到这个信号后应该清理资源而不是尝试重连，避免新旧连接之间的竞争。实际使用中，建议客户端监听WebSocket的`onclose`事件，判断是否是被踢下线（可以通过关闭码区分），如果是就提示用户"账号在其他地方登录"。

## 消息处理与路由

### 消息接收与安全验证

当客户端通过WebSocket发送消息时，`handleMessage`方法会被调用。这个方法首先从session中获取用户ID，这个ID是握手阶段验证通过后存储的，可以认为是可信的。然后解析JSON消息体，映射到`ChatMessage`对象。

一个关键的安全措施是：我们强制将`sendId`字段设置为从Token中提取的用户ID，而忽略客户端传递的sendId。这是因为客户端是不可信的，恶意用户可能伪造sendId来冒充其他用户发消息。通过强制覆盖，我们保证了消息发送者的身份是经过认证的。

消息的`chatType`字段决定了后续的处理流程。值为1表示群聊，会调用`handleGroupChat`；值为2表示私聊，会调用`handlePrivateChat`。如果chatType为空或不在预期范围，我们会记录警告日志但不会抛出异常——这种宽容策略是为了提高系统的健壮性，避免因为客户端的一些非关键错误（比如心跳包格式不对）导致连接断开。

```java
@Override
public void handleMessage(WebSocketSession session, WebSocketMessage<?> message) {
    String userId = sessionToUid.get(session.getId());
    String payload = ((TextMessage) message).getPayload();

    // 解析消息
    ChatMessage wsMessage = objectMapper.readValue(payload, ChatMessage.class);

    // 强制设置发送者ID（防止伪造）
    wsMessage.setSendId(userId);

    // 根据类型路由
    if (wsMessage.getChatType().equals(ChatType.GROUP.getValue())) {
        handleGroupChat(wsMessage);
    } else if (wsMessage.getChatType().equals(ChatType.SINGLE.getValue())) {
        handlePrivateChat(wsMessage);
    }
}
```

### 私聊消息的处理流程

私聊消息的处理相对简单直接。首先调用`ChatService.savePrivateChat`将消息持久化到MongoDB的`chat_log`集合。持久化是异步的，不会阻塞消息推送——即使保存失败，也不影响实时通信，用户依然能收到消息，只是这条消息不会出现在历史记录中。

消息保存后，通过`sendByUserIds`方法将消息推送给接收者。这个方法会在`uidToSession`中查找接收者的WebSocket连接，如果找到就序列化消息为JSON并通过`session.sendMessage`发送。如果接收者不在线（连接不在映射表中），消息不会被推送，但因为已经持久化，接收者上线后可以查询历史记录获取。

这里有一个设计上的取舍：我们没有实现离线消息推送机制。也就是说，用户上线时不会自动收到离线期间的消息，需要主动查询历史记录。这种设计简化了服务器逻辑，但牺牲了一些用户体验。如果要实现离线推送，需要在用户上线时（`afterConnectionEstablished`）查询数据库，找出该用户未读的消息并推送，同时需要维护消息的已读状态。对于当前的办公助手场景，主动查询历史记录是可以接受的。

```mermaid
sequenceDiagram
    participant UserA as 用户A客户端
    participant Handler as ChatWebSocketHandler
    participant Service as ChatService
    participant Mongo as MongoDB
    participant UserB as 用户B客户端

    UserA->>Handler: WebSocket消息<br/>{chatType:2, recvId:"B", content:"Hello"}

    Handler->>Handler: 从session提取userId="A"
    Handler->>Handler: wsMessage.setSendId("A")

    Handler->>Handler: handlePrivateChat(wsMessage)

    Handler->>Service: savePrivateChat(wsMessage)
    Service->>Mongo: save(chatLog)
    Mongo-->>Service: 保存成功

    Handler->>Handler: sendByUserIds(wsMessage, "B")
    Handler->>Handler: 从uidToSession获取B的session

    alt 用户B在线
        Handler->>Handler: session.sendMessage(wsMessage)
        Handler-->>UserB: 推送消息
        UserB->>UserB: 显示消息"Hello"
    else 用户B离线
        Handler->>Handler: 用户不在线，跳过推送
        Note over Handler: 消息已持久化<br/>B上线后可查历史
    end
```

### 群聊消息的定向推送机制

群聊消息的处理比私聊更复杂。我们实现了真正的多群聊功能，每个群有独立的`conversationId`和成员列表，支持创建多个独立的群聊。

当处理群聊消息时，`handleGroupChat`方法会执行以下步骤：

1. **持久化消息**：首先调用`ChatService.saveGroupChat`将消息保存到MongoDB
2. **自动添加发送者**：检查发送者是否是群成员，如果不是则自动添加（兼容性处理）
3. **查询群成员**：从`group_member`表中查询该群的所有成员ID列表
4. **定向推送**：只向群成员推送消息，而不是广播给所有在线用户

这种设计实现了群聊消息的隔离——群A的消息只推送给群A的成员，群B的用户不会收到。这保证了多群聊场景下的消息准确性和隐私性。

**群成员自动添加机制**：当用户发送群聊消息时，后端会自动检查发送者是否已经是群成员。如果不是，会自动将其添加到群成员表。这种设计提供了良好的兼容性——即使���端忘记调用创建群的API，后端也能自动处理，降低了前后端的耦合度。

**回退机制**：如果数据库中没有找到群成员记录（可能是旧数据或异常情况），系统会回退到广播模式，向所有在线用户推送消息。这保证了系统的健壮性，避免因为数据异常导致消息无法发送。

值得注意的是，发送者本人也会收到这条消息的回显。这是群聊的常见实现方式——客户端发送消息后立即在界面上显示，然后服务器推送消息，发送者再次收到（通常客户端会根据消息ID去重）。这种设计保证了所有��户看到消息的顺序是一致的，都是服务器确认后的顺序。

```java
private void handleGroupChat(ChatMessage message) {
    // 1. 保存消息到数据库
    chatService.saveGroupChat(message);

    // 2. 获取群ID
    String groupId = message.getConversationId();

    // 3. 自动添加发送者到群成员（如果还不是）
    String senderId = message.getSendId();
    if (!groupService.isMember(groupId, senderId)) {
        groupService.addMember(groupId, senderId);
    }

    // 4. 查询群成员列表
    List<String> memberIds = groupService.getGroupMemberIds(groupId);

    // 5. 定向推送给群成员
    if (!memberIds.isEmpty()) {
        sendByUserIds(message, memberIds.toArray(new String[0]));
        log.info("群聊消息已推送: groupId={}, memberCount={}", groupId, memberIds.size());
    } else {
        // 回退：广播给所有在线用户
        sendByUserIds(message);
        log.warn("群{}无成员记录，回退到广播模式", groupId);
    }
}
```

**群聊管理功能**：系统提供了完整的群聊管理API：

- `POST /v1/group/create` - 创建群聊，指定群名称和成员列表
- `GET /v1/group/{groupId}/members` - 获取群成员列表
- `POST /v1/group/members/add` - 添加群成员
- `DELETE /v1/group/{groupId}/members/{userId}` - 移除群成员

前端在创建群聊时，应该先调用创建群聊API保存群成员关系，然后再发送WebSocket欢迎消息。这样可以确保所有被邀请的成员都能正确接收到后续的群聊消息。

**数据模型**：群成员关系存储在`group_member`集合中，包含`groupId`和`userId`的映射关系，并在两个字段上建立了复合索引以优化查询性能。

## AI智能路由集成

### 从聊天到AI的连接

AIWorkHelper与普通聊天系统的最大区别在于AI的深度集成。用户不仅可以与其他用户聊天，还可以与AI助手交互来完成各种任务。在架构设计上，我们没有将AI聊天作为一个独立的聊天类型，而是在群聊的基础上构建了AI交互能力。

当用户在群聊中@AI助手或者发送特定格式的消息时，客户端会调用HTTP API的AI聊天接口，而不是通过WebSocket。这个设计决策是经过考虑的：AI处理可能需要较长时间（几秒甚至更久），如果通过WebSocket同步等待，会阻塞消息处理线程。使用HTTP API，客户端可以显示"正在思考"的状态，服务器处理完成后再通过WebSocket主动推送结果。

`ChatService.handleAIChat`方法是AI交互的入口。它接收用户ID、消息内容和会话ID，然后调用`AIRouter.route`进行智能路由。路由器会使用大模型分析用户输入的意图，选择最合适的Handler来处理。比如用户说"帮我创建一个待办"，路由器会选择`TodoAIHandler`；用户说"今天天气怎么样"，路由器会选择`DefaultAIHandler`进行闲聊。

这种基于大模型的意图识别比传统的关键词匹配要灵活得多。用户可以用各种自然语言表达同一个意图，系统都能准确理解。而且新增功能时，只需要实现一个新的Handler并注册到路由器，不需要维护复杂的关键词规则。

```java
public String handleAIChat(String userId, String content, String conversationId) {
    try {
        // 智能路由到合适的Handler
        String aiResponse = aiRouter.route(userId, content, conversationId);
        return aiResponse;
    } catch (Exception e) {
        log.error("AI聊天处理失败", e);
        return "抱歉，AI服务暂时不可用，请稍后再试。";
    }
}
```

### 会话历史的管理

AI对话需要上下文才能进行连贯的交流。`AIServiceImpl`维护了一个内存中的会话历史缓存`conversationHistory`，它是一个`ConcurrentHashMap`，key是会话ID，value是消息列表。

当用户发起AI聊天时，系统会先从缓存中获取该会话的历史记录。如果缓存中没有（比如服务器重启后），会尝试从MongoDB加载最近10条消息。这种冷启动机制保证了即使服务重启，用户的对话上下文也不会完全丢失。

每次AI响应后，用户消息和AI响应都会被添加到历史记录中。为了防止历史记录无限增长，我们设置了一个阈值：当消息数量超过20条（10轮对话）时，会裁剪掉最早的消息，只保留最近的。这是因为大模型的上下文窗口是有限的，太长的历史反而会影响效果，而且占用内存。

当前的实现将历史存储在单机内存中，这在多实例部署时会有问题——不同实例的历史是不共享的，用户的请求如果路由到不同实例，上下文会丢失。生产环境中应该使用Redis来存储会话历史，实现跨实例共享。另一个优化方向是对历史消息进行压缩或摘要，用向量数据库存储长期记忆，只在内存中保留短期上下文。

```mermaid
graph TB
    A[用户发送消息]
    B[AIService.chat]
    C{缓存中有历史?}
    D[从缓存获取]
    E[从MongoDB加载最近10条]
    F[将用户消息添加到历史]
    G[调用通义千问API<br/>传入完整历史]
    H[大模型生成回复]
    I[将AI响应添加到历史]
    J{历史长度>20?}
    K[裁剪旧消息保留最近20条]
    L[直接保存]
    M[返回AI响应]

    A --> B
    B --> C
    C -->|有| D
    C -->|没有| E
    D --> F
    E --> F
    F --> G
    G --> H
    H --> I
    I --> J
    J -->|是| K
    J -->|否| L
    K --> M
    L --> M

    style G fill:#e1f5ff
    style H fill:#ffe1e1
```

## 数据持久化设计

### ChatLog实体结构

所有的聊天消息都会被持久化到MongoDB的`chat_log`集合。`ChatLog`实体的设计考虑了查询效率和存储空间的平衡。核心字段包括：

- `conversationId`：会话ID，是查询的主要条件，建立了索引。群聊为每个群的独立ID（如"group_1234567890"），私聊通过双方用户ID生成
- `sendId`和`recvId`：发送者和接收者的用户ID。群聊时recvId为空
- `chatType`：消息类型，1为群聊、2为私聊，用于区分不同的聊天场景
- `msgContent`：消息文本内容
- `sendTime`：发送时间戳，用于排序和查询历史记录

在`conversationId`字段上建立索引是出于性能考虑。查询历史记录时，我们总是按会话ID过滤，索引能够将查询时间从O(n)降低到O(log n)。如果未来需要支持按时间范围查询，可以建立`(conversationId, sendTime)`的复合索引，进一步优化查询性能。

值得注意的是，当前的设计中AI的响应消息并没有存储到chat_log中。这是因为AI响应通常是实时生成的，不需要持久化。但这也意味着会话历史的冷启动只能恢复用户的消息，无法恢复AI的响应。一个改进方案是在`chatType`中增加一个值（比如3）表示AI消息，将AI响应也存储下来，这样历史记录就完整了。

```java
@Data
@Document(collection = "chat_log")
public class ChatLog {
    @Id
    private String id;

    @Indexed  // 建立索引以优化查询
    @Field("conversationId")
    private String conversationId;

    @Field("sendId")
    private String sendId;

    @Field("recvId")
    private String recvId;

    @Field("chatType")
    private Integer chatType;

    @Field("msgContent")
    private String msgContent;

    @Field("sendTime")
    private Long sendTime;
}
```

### 会话ID的生成策略

私聊场景下的会话ID生成是一个有趣的设计。我们需要保证双向聊天使用同一个会话ID——A和B聊天、B和A聊天，应该是同一个会话。`generateConversationId`方法的实现是将两个用户ID排序后拼接。

排序是关键，它保证了无论是A→B还是B→A，生成的会话ID都是一样的。比如用户ID分别是"user123"和"user456"，排序后总是"user123_user456"，不会因为发送者不同而产生两个会话。

这种简单的拼接方式在用户量较小时是可行的，但有两个潜在问题：一是如果用户ID很长，会话ID也会很长，占用存储空间；二是用户ID可能暴露在会话ID中，有一定的隐私风险。Go版本中使用了SHA256哈希来解决这两个问题——对排序后的用户ID计算哈希，取前22位作为会话ID，既保证了唯一性又控制了长度。Java版本当前的实现比较简化，未来可以参考Go版本优化。

## 连接生命周期管理

### 异常处理与资源清理

WebSocket连接在运行过程中可能因为各种原因异常断开：网络故障、客户端崩溃、服务器重启等。`ChatWebSocketHandler`实现了完整的生命周期管理，保证在任何情况下都能正确清理资源。

`handleTransportError`方法会在连接发生传输错误时被调用，比如网络中断、读写超时。我们在这个方法中记录错误日志并调用`closeConnection`清理连接。`afterConnectionClosed`方法会在连接正常关闭时被调用，同样执行清理逻辑。

`closeConnection`方法的实现顺序很重要：先从`sessionToUid`中移除，获取用户ID，然后从`uidToSession`中移除，最后关闭WebSocket会话。这个顺序保证了即使在清理过程中发生异常，也能尽可能地完成清理。如果反过来先关闭会话再移除映射，关闭失败时映射表就无法清理，导致内存泄漏。

使用`ConcurrentHashMap`也提供了一定的异常容忍能力。即使多个线程同时清理同一个连接（虽然不应该发生），也不会导致Map的结构被破坏。我们使用了`remove`方法的返回值来判断是否真的移除了元素，避免重复清理。

```java
private void closeConnection(WebSocketSession session) {
    // 先从反向映射中获取userId并移除
    String userId = sessionToUid.remove(session.getId());

    // 如果成功移除，再从正向映射中移除
    if (userId != null) {
        uidToSession.remove(userId);
        log.info("清理连接映射: userId={}", userId);
    }

    // 最后关闭会话
    if (session.isOpen()) {
        try {
            session.close();
        } catch (IOException e) {
            log.error("关闭WebSocket会话失败", e);
        }
    }
}
```

### 心跳与超时控制

当前的实现中，我们还没有加入心跳机制。WebSocket协议本身有ping/pong帧用于保活，但Spring WebSocket默认没有启用。在生产环境中，建议实现应用层的心跳：客户端每隔一定时间（比如30秒）发送一个心跳消息，服务器更新该连接的最后活跃时间。同时启动一个定时任务，定期检查所有连接，如果某个连接超过一定时间（比如2分钟）没有任何消息，就主动关闭。

这种超时控制能够及时清理僵尸连接——客户端异常退出、网络异常断开但TCP连接还在的情况。没有超时控制，这些连接会一直占用服务器资源，而且映射表中会存在无效的条目，导致消息推送失败但无法察觉。

实现心跳的方式可以是客户端定时发送一个特殊的JSON消息，比如`{type: "ping"}`，服务器识别到后回复`{type: "pong"}`，双方都不对这种消息做业务处理。这比使用WebSocket协议层的ping/pong帧更灵活，因为我们可以在心跳消息中携带额外信息，比如客户端状态、未读消息数等。

## 性能优化与扩展性

### 当前方案的性能特点

我们的聊天服务在设计上优先考虑了实现的简洁性和代码的可维护性，在性能上也做了一些优化但并不激进。主要的性能特点包括：

首先是双向映射表的使用，这是一个典型的空间换时间的策略。维护两个Map确实占用了双倍的内存，但换来的是O(1)的查找性能。在连接数量达到数万级别之前，内存占用是可以接受的，而查找性能的提升是立即可见的。

其次是消息的异步持久化。我们没有等待数据库写入完成才推送消息，而是在保存的同时就推送。这意味着即使MongoDB暂时不可用或者慢了，也不会影响实时通信的体验。当然代价是消息可能保存失败，但在办公场景中，实时性比历史记录的完整性更重要。

第三是使用`ConcurrentHashMap`而非加锁的普通Map。虽然两者都能保证线程安全，但`ConcurrentHashMap`的并发性能要好得多，尤其是在读多写少的场景（消息推送远多于连接建立/断开）。分段锁的设计让多个线程可以同时操作不同段的数据，而读操作几乎不需要等待。

### 水平扩展的挑战

当前的单机架构在连接数达到一定规模后会遇到瓶颈。虽然WebSocket的性能很好，单机可以支撑几万个并发连接，但办公系统的用户基数可能更大，而且考虑到高可用性，多实例部署是必然的。

水平扩展的主要挑战在于消息路由。假如有两台服务器A和B，用户1连接到A，用户2连接到B，当用户1给用户2发消息时，消息到达服务器A，但用户2的连接在服务器B上，A无法直接推送。

解决方案是引入消息队列（比如Redis Pub/Sub或RabbitMQ）。服务器A将消息发布到消息队列，服务器A和B都订阅该队列，B收到消息后检查用户2是否在自己的连接池中，如果是就推送。这种方案的优点是服务器之间无需知道彼此的存在，新增或下线服务器不影响现有服务器。缺点是增加了架构复杂度，需要维护额外的消息队列组件。

另一个方案是使用一致性哈希和连接注册表。在Redis中维护用户ID到服务器地址的映射，发送消息前先查询接收者在哪台服务器，然后通过HTTP或RPC调用该服务器的推送接口。这种方案的优点是消息路由更精确，不需要所有服务器都处理每条消息。缺点是增加了Redis的访问频率，而且服务器下线时需要重新路由连接。

```mermaid
graph LR
    subgraph "水平扩展架构（使用消息队列）"
        A[用户1] -->|WebSocket| B[服务器A]
        C[用户2] -->|WebSocket| D[服务器B]

        B --> E[Redis Pub/Sub]
        D --> E

        E --> F{消息分发}

        F -->|订阅| B
        F -->|订阅| D

        B -.->|用户1在本机| A
        D -.->|用户2在本机| C
    end

    Note1[用户1发送消息] --> B
    Note2[服务器A发布到消息队列] --> E
    Note3[所有服务器收到消息] --> F
    Note4[服务器B推送给用户2] --> C

    style E fill:#ffe1e1
```

### 消息可靠性保障

当前的实现中，消息的可靠性并不是100%保证的。虽然消息会持久化到数据库，但在几种情况下消息可能丢失：

一是持久化失败时，我们只记录了日志但没有重试机制。如果MongoDB暂时不可用或者达到了写入上限，这段时间的消息就无法保存。改进方案是引入本地队列，持久化失败的消息先放入队列，后台线程定期重试。

二是推送失败时，比如用户刚好掉线了，消息就发送不出去。虽然消息已保存，用户可以查历史，但没有主动通知机制。改进方案是实现离线消息推送：维护未读消息表，用户上线时主动推送，推送成功后标记为已读。

三是在水平扩展场景下，如果消息队列丢失了一条消息，某些服务器就收不到，那个服务器上的用户就接收不到这条消息。改进方案是在消息中加入序列号，接收方检测到序列号跳跃时，主动向发送方请求遗漏的消息。

对于办公助手这种非关键业务，当前的可靠性水平是可以接受的。但如果是金融交易、医疗等关键场景，就需要实现端到端的消息确认机制，包括客户端确认、服务器确认、数据库确认等多重保障。

## 总结与展望

AIWorkHelper-Java的聊天服务在架构设计上体现了工程实践中的权衡艺术。我们没有追求最高的性能或最完善的功能，而是在当前的业务需求、团队能力和时间成本之间找到了一个合理的平衡点。

通过WebSocket提供的全双工通信能力，我们实现了流畅的实时聊天体验。通过双向映射表的设计，保证了消息推送的高效性。通过JWT认证和强制sendId覆盖，保障了系统的安全性。通过AI路由器的集成，让聊天不仅是沟通工具，更是与AI交互的自然入口。

当前方案的不足之处也很明显：没有心跳机制、缺乏离线推送、不支持水平扩展、消息可靠性有待提升。这些都是后续可以优化的方向。在实际演进过程中，建议根据业务的实际需求来选择优化重点——如果用户反馈离线消息获取不便，就优先实现离线推送；如果连接经常异常断开，就优先加入心跳；如果用户量快速增长，就优先考虑水平扩展方案。

技术架构不应该一步到位追求完美，而应该随着业务的发展逐步演进。当前的架构为未来的扩展留下了足够的空间，分层的设计让我们可以独立优化每一层，而不影响其他层。这种渐进式的演进方式，既控制了初期的开发成本，又保证了系统的可持续发展。
