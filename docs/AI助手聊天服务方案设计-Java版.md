# AI助手聊天服务方案设计（Java版）

在企业办公场景中，员工经常需要处理待办事项、发起各类审批、查询公司制度规范等日常事务。传统的方式是通过不同的系统入口分别操作，效率较低且学习成本高。为了解决这个问题，本项目实现了一套智能AI助手系统，让员工可以通过自然语言对话的方式完成各种办公操作。

本系统的核心理念是：让AI不仅能理解用户在说什么，还能知道该找谁去做，以及怎么做。基于这个思路，我设计了一套"智能路由+专业处理器"的双层架构。用户只需要用自然语言描述需求，系统会自动识别意图，选择合适的处理器来执行相应的业务操作。

在技术选型上，Java版本选择了更加轻量级的实现方案。与Go版本使用LangChain框架不同，Java版本直接基于Spring Boot构建，通过RestTemplate调用阿里云DashScope API（通义千问）来实现LLM能力。这种设计的好处是依赖更少、逻辑更加清晰可控，开发者可以完全掌握每一个细节的实现。当然，这也意味着需要自己实现一些在LangChain中已经封装好的功能，比如智能路由、对话记忆管理等。

## 1. 整体架构设计

AI助手聊天服务的架构设计遵循了"分层解耦、职责单一"的原则。整个系统分为路由层和处理器层两个核心层次，每一层都有明确的职责边界。这种设计的好处是扩展性强，比如要新增一个"会议管理"功能，只需要实现一个新的Handler并在配置类中注册即可，不需要改动核心路由逻辑。

```mermaid
graph TB
    subgraph 用户交互层
        A[HTTP API] --> B[ChatController]
        C[WebSocket] --> D[ChatWebSocketHandler]
    end

    subgraph 服务层
        B --> E[ChatService]
        D --> E
        E --> F[AIRouter<br/>智能路由器]
    end

    subgraph 路由决策
        F --> G[LLM分析意图]
        G --> H{选择处理器}
    end

    subgraph 处理器层
        H -->|todo| I[TodoAIHandler<br/>待办处理器]
        H -->|approval| J[ApprovalAIHandler<br/>审批处理器]
        H -->|knowledge| K[KnowledgeAIHandler<br/>知识库处理器]
        H -->|default| L[DefaultAIHandler<br/>默认处理器]
    end

    subgraph 业务执行
        I --> M[TodoService]
        J --> N[ApprovalService]
        K --> O[KnowledgeService]
        L --> P[AIService]
    end

    subgraph 数据存储层
        M --> Q[(MongoDB)]
        N --> Q
        P --> Q
    end

    subgraph 记忆管理
        P --> S[ConversationHistory<br/>对话历史缓存]
    end
```

从这张架构图可以看出，整个AI助手聊天服务的核心是智能路由器（AIRouter）。当用户发送一条消息时，不管是通过HTTP API还是WebSocket，最终都会进入ChatService，然后由AIRouter调用LLM分析这条消息的意图，根据分析结果选择最合适的处理器。每个处理器都专注于特定领域的任务，比如TodoAIHandler负责所有待办相关的操作，ApprovalAIHandler处理审批流程，KnowledgeAIHandler负责知识库的查询和更新。如果用户的问题不属于任何专业领域，比如闲聊或者通用问答，就会交给DefaultAIHandler来处理。

这套架构有几个关键的设计亮点。第一是路由决策的智能化，我们不是用关键词匹配这种简单粗暴的方式，而是让LLM真正理解用户的意图。比如用户说"明天下午3点前要完成那个报告"，路由器能够识别出这是创建待办的需求，即使句子里没有出现"待办"这个词。第二是处理器的插件化设计，每个处理器都实现了统一的AIHandler接口，新增处理器就像注册一个Spring Bean一样简单。

记忆管理是另一个重要的设计。Java版本通过ConcurrentHashMap实现了多会话隔离的记忆机制，每个会话的对话历史都单独存储，互不干扰。这样用户A和AI聊到一半，切换到别的页面，稍后回来继续聊时，AI还能记得之前的上下文。

## 2. 智能路由系统设计

智能路由系统是整个AI助手的大脑，它的职责是理解用户意图并做出正确的分发决策。在设计这个系统时，面临的最大挑战是：如何让路由既准确又高效？准确性要求路由器能够正确识别用户的真实需求，不能把"查询待办"误判为"创建待办"；高效性要求路由决策的时间要短，用户不能等太久。

### 2.1 路由决策流程

路由器的决策过程可以分为四个关键步骤：上下文准备、意图分析、处理器选择、结果执行。整个流程既保证了决策的准确性，又通过降级策略确保了系统的可靠性。

```mermaid
flowchart TB
    A[用户输入] --> B[ChatService.handleAIChat]
    B --> C[AIRouter.route]
    C --> D{是否有注册的Handler?}
    D -->|否| E[使用默认Handler]
    D -->|是| F[构建路由提示词]
    F --> G[调用LLM分析意图]
    G --> H[解析LLM响应]
    H --> I{解析成功?}
    I -->|失败| E
    I -->|成功| J{Handler存在?}
    J -->|否| E
    J -->|是| K[调用指定Handler]
    K --> L[返回处理结果]
    E --> L
```

从这个流程图可以看出，路由决策的核心是LLM分析环节。路由器会把用户的当前输入以及所有可用处理器的描述组装成一个提示词，发送给大模型。LLM会基于这些信息做出判断，返回最合适的处理器名称。这种设计的巧妙之处在于，我们完全依赖LLM的理解能力来做意图识别，而不是编写复杂的规则或者训练分类模型。

传统的意图识别通常有两种方案：关键词匹配和分类模型。关键词匹配太僵硬，比如用户说"明天下午3点前要完成那个报告"，这句话里根本没有"待办"这个词，关键词匹配就会失效。分类模型虽然准确性更高，但需要大量标注数据，而且每次新增处理器都要重新训练模型，维护成本很高。

而我们的方案不需要任何标注数据，也不需要训练。只要为每个处理器写好Name和Description，LLM就能根据这些描述做出合理的判断。更重要的是，这个方案天然支持扩展，新增处理器只需要在配置类里注册一行代码，路由逻辑完全不用改动。

AIRouter是整个路由系统的核心实现，下面是其关键代码：

```java
@Component
public class AIRouter {
    private final Map<String, AIHandler> handlers = new HashMap<>();
    private AIHandler defaultHandler;

    public String route(String userId, String userInput, String conversationId) {
        // 如果没有注册任何Handler，使用默认Handler
        if (handlers.isEmpty()) {
            return defaultHandler.handle(userId, userInput, conversationId);
        }

        // 使用LLM分析用户输入并选择合适的Handler
        String selectedHandler = selectHandler(userInput);

        // 根据选择的Handler处理请求
        if (selectedHandler != null && handlers.containsKey(selectedHandler)) {
            return handlers.get(selectedHandler).handle(userId, userInput, conversationId);
        }

        // 没有找到合适的Handler，使用默认Handler兜底
        return defaultHandler.handle(userId, userInput, conversationId);
    }
}
```

这段代码展示了路由器的核心逻辑。route方法首先检查是否有注册的处理器，然后调用selectHandler方法让LLM分析用户意图，最后根据分析结果调用相应的处理器。如果任何环节出现问题，都会降级到默认处理器，保证用户始终能得到响应。

### 2.2 处理器注册机制

每个处理器都需要实现AIHandler接口，这个接口定义了三个方法：getName()返回处理器的唯一标识，getDescription()返回处理器的功能描述，handle()执行实际的业务逻辑。路由器在初始化时会收集所有处理器的Name和Description，然后生成一个提示词模板，告诉LLM有哪些处理器可用，每个处理器能做什么。

```java
public interface AIHandler {
    String getName();           // 处理器名称
    String getDescription();    // 处理器描述
    String handle(String userId, String userInput, String conversationId);
}
```

处理器的注册通过Spring的依赖注入和配置类来完成。RouterConfig负责在应用启动时注册所有处理器：

```java
@Configuration
public class RouterConfig {
    @Bean
    public String initializeRouter() {
        // 注册专业处理器
        aiRouter.registerHandler(todoAIHandler);
        aiRouter.registerHandler(approvalAIHandler);
        aiRouter.registerHandler(knowledgeAIHandler);

        // 设置默认Handler（必须最后设置）
        aiRouter.setDefaultHandler(defaultAIHandler);

        return "AI路由器配置完成";
    }
}
```

这种注册机制的好处是扩展性极强。比如未来要增加一个"会议管理"功能，只需要实现一个MeetingAIHandler，然后在RouterConfig里注册就行了，完全不需要修改路由器的代码。而且处理器之间是完全解耦的，TodoAIHandler的实现不会影响到ApprovalAIHandler，每个团队成员可以独立开发各自负责的处理器。

### 2.3 路由提示词设计

路由决策的准确性很大程度上依赖于提示词的设计。Java版本使用的提示词模板参考了LangChain的MultiPromptRouter设计：

```java
private String buildRoutingPrompt(String userInput, String handlerDescriptions) {
    return String.format("""
        Given a raw text input to a language model select the model prompt
        best suited for the input. You will be given the names of the
        available prompts and a description of what the prompt is best suited for.

        Return a JSON object formatted like:
        {
          "destination": "handler_name",
          "reason": "why this handler is selected"
        }

        REMEMBER: "destination" MUST be one of the candidate prompt names
        specified below OR it can be "DEFAULT" if the input is not well
        suited for any of the candidate prompts.

        << CANDIDATE PROMPTS >>
        %s

        << INPUT >>
        %s

        Please respond with ONLY the JSON object, no additional text.
        """, handlerDescriptions, userInput);
}
```

这个提示词模板的关键在于定义了清晰的输出格式规范。LLM被训练成能够遵循这种格式，每次输出都会包含"destination"和"reason"字段。路由器会解析LLM的输出，提取出要调用的处理器名称。如果返回的是"DEFAULT"或者无法解析，就会降级到默认处理器。

### 2.4 降级策略设计

路由系统的可靠性是重点考虑的问题。万一LLM返回了一个不存在的处理器名称怎么办？万一LLM的输出格式不对，解析失败怎么办？为了应对这些异常情况，设计了多层降级策略。

第一层降级是默认处理器。如果路由器发现选中的处理器不存在，或者根本没有选中任何处理器，就会自动把请求转给DefaultAIHandler。DefaultAIHandler是一个通用的对话处理器，它不调用任何业务工具，只是用LLM进行普通的对话，这样至少能保证用户得到一个有意义的回复。

第二层降级是错误处理。在调用处理器的过程中，可能会遇到各种异常，比如业务逻辑出错、数据库连接超时等。每个处理器内部都有try-catch包裹，出现异常时会返回一个友好的错误提示，而不是直接抛出技术异常给用户。

这种多层保护的设计让系统具有很好的鲁棒性。即使某个环节出了问题，用户也能得到一个合理的响应，而不是系统崩溃或者返回一堆技术错误信息。

## 3. Agent设计

Agent是整个AI助手系统最核心的组件，它让AI真正具备了自主完成任务的能力。什么是Agent？简单来说，Agent就是能够理解用户意图、自主规划步骤、选择合适工具、执行操作并最终完成任务的智能体。没有Agent，AI只能聊天；有了Agent，AI才能真正"干活"。

在设计Agent时，最大的挑战是：如何让LLM不仅理解用户要什么，还能自己规划步骤、选择工具、执行操作，最终完成任务？这需要Agent具备推理能力、规划能力和执行能力。

### 3.1 Agent执行机制

Go版本使用LangChain框架实现了标准的ReAct（Reasoning and Acting）模式Agent，这是一个多轮"思考-行动-观察"的循环过程。Agent会持续循环，直到任务完成或达到最大步数限制。每一轮循环中，LLM都会基于当前掌握的信息做出判断：我现在知道了什么？还缺什么？下一步应该做什么？

Java版本采用了不同的实现策略。由于没有引入LangChain框架，我们通过精心设计的提示词工程，实现了一种"压缩式Agent"——把Go版本Agent需要多轮循环才能完成的"工具选择→参数构造→执行→观察"过程，压缩成了一次高质量的LLM调用加上代码层面的工具执行。

```mermaid
flowchart TB
    subgraph Go版本_ReAct循环
        A1[用户输入] --> B1[第1轮: 分析任务]
        B1 --> C1[调用user_list工具]
        C1 --> D1[观察: 获得用户ID]
        D1 --> E1[第2轮: 继续分析]
        E1 --> F1[调用time_parser工具]
        F1 --> G1[观察: 获得时间戳]
        G1 --> H1[第3轮: 执行任务]
        H1 --> I1[调用todo_add工具]
        I1 --> J1[返回结果]
    end

    subgraph Java版本_压缩式Agent
        A2[用户输入] --> B2[单次LLM调用]
        B2 --> C2[意图分析 + 参数提取 + 时间计算]
        C2 --> D2[代码层: 用户名转ID]
        D2 --> E2[代码层: 调用业务Service]
        E2 --> F2[返回结果]
    end
```

这两种方式各有优劣。Go版本的ReAct循环更加灵活，能够处理复杂的多步骤任务，LLM可以根据中间结果动态调整执行策略。Java版本的压缩式Agent效率更高，只需要一次LLM调用就能完成分析，但对提示词的设计要求更高，需要把所有可能的情况都考虑到。

### 3.2 Java版本Agent的工作原理

Java版本的Agent工作原理可以概括为"一次理解，多步执行"。在一次LLM调用中完成所有的意图分析和参数提取，然后在代码层面顺序执行各种工具操作。

```mermaid
sequenceDiagram
    participant User as 用户
    participant Handler as TodoAIHandler
    participant LLM as DashScope LLM
    participant UserSvc as UserService
    participant TodoSvc as TodoService

    User->>Handler: "帮我给张三创建一个待办，明天下午3点前完成季度报告"

    Note over Handler: Agent核心: 单次LLM调用完成所有分析
    Handler->>Handler: 构建Agent提示词<br/>注入时间上下文<br/>定义输出格式
    Handler->>LLM: 发送Agent提示词

    Note over LLM: LLM在一次调用中完成:<br/>1. 识别action=add<br/>2. 提取title=季度报告<br/>3. 计算deadlineAt时间戳<br/>4. 提取executeIds=[张三]

    LLM-->>Handler: {"action":"add","parameters":{"title":"季度报告","deadlineAt":1699347600,"executeIds":["张三"]}}

    Note over Handler: 代码层工具执行
    Handler->>Handler: 解析JSON，发现executeIds包含中文"张三"
    Handler->>UserSvc: getUserIdByName("张三")
    UserSvc-->>Handler: "user_123"

    Handler->>Handler: 构建TodoRequest
    Handler->>TodoSvc: create(TodoRequest)
    TodoSvc-->>Handler: "todo_456"

    Handler-->>User: "待办创建成功! 标题: 季度报告, 待办ID: todo_456"
```

从这个时序图可以看出，Java版本的Agent把Go版本需要多轮LLM调用的过程压缩成了一次。关键在于提示词的设计，它需要包含足够的上下文信息，让LLM能够一次性完成所有的分析工作。

### 3.3 Agent提示词工程

Agent能够正确推理和行动，很大程度上依赖于提示词的设计。Java版本的Agent提示词需要完成Go版本多个工具才能完成的工作，因此设计上更加复杂和精细。

**提示词的核心结构**

一个完整的Agent提示词包含以下几个部分：

1. **任务描述**：告诉LLM需要分析什么，做什么判断
2. **时间上下文**：注入当前时间戳、明天0点时间戳，以及计算示例
3. **输出格式规范**：明确定义JSON结构，每个字段的含义和类型
4. **工具依赖说明**：告诉LLM某些字段需要怎样处理

以待办处理器的Agent提示词为例：

```java
private String analyzeIntent(String userInput) throws Exception {
    long currentTimestamp = System.currentTimeMillis() / 1000;

    // 计算明天0点的时间戳
    LocalDate tomorrow = LocalDate.now().plusDays(1);
    long tomorrowMidnightTs = tomorrow.atStartOfDay()
        .atZone(ZoneId.systemDefault()).toEpochSecond();

    String prompt = String.format("""
        Analyze user input to extract todo operation and parameters.

        User input: %s
        Current Unix timestamp (seconds): %d
        Tomorrow midnight (00:00): %d

        Return JSON with:
        {
          "action": "add|find|list|query|update|delete",
          "parameters": {
            "title": "todo title",
            "desc": "description",
            "deadlineAt": MUST_BE_PURE_NUMBER,
            "executeIds": ["user IDs or names"]
          }
        }

        CRITICAL deadlineAt calculation rules:
        - MUST be a pure integer Unix timestamp in seconds
        - NEVER use expressions like: 1763524253 + 86400

        Time calculation examples:
        - Tomorrow 9AM = %d + (9 * 3600) = %d
        - Tomorrow 2PM = %d + (14 * 3600) = %d

        Formula: tomorrow_midnight_timestamp + (hour * 3600) + (minute * 60)

        Action mapping: "创建"→"add", "查询"→"find"
        Return JSON only, no markdown.
        """,
        userInput, currentTimestamp, tomorrowMidnightTs,
        tomorrowMidnightTs, tomorrowMidnightTs + 9 * 3600,
        tomorrowMidnightTs, tomorrowMidnightTs + 14 * 3600);

    return callLLM(prompt);
}
```

这个提示词有几个关键设计：

**第一是时间上下文的注入**。Go版本有独立的TimeParser工具，需要单独调用LLM来解析时间。Java版本把时间计算的上下文直接注入到提示词中，包括当前时间戳、明天0点时间戳、以及具体的计算公式和示例。LLM看到这些信息后，就能准确计算出"明天下午3点"对应的Unix时间戳。

**第二是输出格式的精确定义**。提示词中明确指定了返回的JSON结构，包括每个字段的名称、类型和含义。特别注意deadlineAt字段强调了"MUST_BE_PURE_NUMBER"，这是因为早期测试中发现LLM有时会返回"1699300000 + 3600"这样的表达式，导致解析失败。

**第三是操作类型的映射规则**。告诉LLM如何把中文动词映射到系统动作，比如"创建"对应"add"，"查询"对应"find"。这样用户可以用自然语言描述需求，LLM会返回程序能理解的操作码。

### 3.4 工具能力的代码层实现

Go版本的Agent通过调用独立的Tool来完成各种辅助任务，比如UserList工具查询用户ID，TimeParser工具解析时间。Java版本没有独立的工具抽象，而是把这些能力内嵌在处理器的代码中。

**用户名转ID能力**

Go版本有一个独立的UserList工具，Agent在需要时调用它来查询用户ID。Java版本在处理器内部实现了同样的功能：

```java
private String handleAddTodo(String userId, JsonNode params) {
    // 处理执行人ID列表
    JsonNode executeIdsNode = params.path("executeIds");
    if (executeIdsNode.isArray()) {
        List<String> executeIds = new ArrayList<>();
        for (JsonNode node : executeIdsNode) {
            String value = node.asText();

            // 智能判断是用户名还是用户ID
            // 如果包含中文或长度不像ObjectId（24位），认为是用户名
            if (value.matches(".*[\\u4e00-\\u9fa5]+.*") || value.length() != 24) {
                // 是用户名，需要转换为ID
                String userIdByName = userService.getUserIdByName(value);
                if (userIdByName != null) {
                    executeIds.add(userIdByName);
                    log.info("用户名 '{}' 转换为ID: {}", value, userIdByName);
                }
            } else {
                // 已经是ID，直接使用
                executeIds.add(value);
            }
        }
        request.setExecuteIds(executeIds);
    }
    // ...
}
```

这段代码的巧妙之处在于它能自动判断LLM返回的是用户名还是用户ID。如果是用户名（包含中文或长度不是24位），就调用UserService查询对应的ID。这样无论用户说"让张三来负责"还是直接提供用户ID，系统都能正确处理。

**时间解析能力**

Go版本的TimeParser工具需要单独调用LLM来解析时间表达式。Java版本通过在Agent提示词中注入时间上下文，让LLM在分析意图的同时就完成时间计算，不需要额外的工具调用。这种方式减少了一次LLM调用，提高了效率。

**结构化输出解析**

Go版本使用LangChain的OutputParser来解析LLM的结构化输出。Java版本使用Jackson的JsonNode来实现相同的功能：

```java
// LLM返回的JSON字符串
String intentJson = analyzeIntent(userInput);

// 解析为JsonNode对象
JsonNode intent = objectMapper.readTree(intentJson);

// 安全地提取各个字段
String action = intent.path("action").asText();
JsonNode params = intent.path("parameters");
String title = params.path("title").asText("未命名待办");
long deadlineAt = params.path("deadlineAt").asLong(0);
```

path方法的好处是可以安全地访问嵌套字段，如果字段不存在会返回空值而不是抛出异常。asText和asLong方法还支持默认值参数，进一步增强了健壮性。

### 3.5 待办创建的完整Agent执行过程

下面用一个具体的例子来展示Java版本Agent是如何工作的。用户说"帮我创建一个待办，明天下午3点前完成季度报告，让张三来负责"。

```mermaid
flowchart TB
    A[用户输入<br/>"帮我创建一个待办，明天下午3点前完成季度报告，让张三来负责"] --> B[TodoAIHandler.handle]

    subgraph Agent分析阶段
        B --> C[构建Agent提示词]
        C --> D[注入时间上下文<br/>currentTs=1699300000<br/>tomorrowMidnight=1699315200]
        D --> E[注入输出格式规范<br/>ResponseSchema]
        E --> F[调用LLM]
        F --> G[LLM返回结构化JSON]
    end

    G --> H["解析JSON<br/>action=add<br/>title=季度报告<br/>deadlineAt=1699347600<br/>executeIds=[张三]"]

    subgraph 工具执行阶段
        H --> I{action类型}
        I -->|add| J[handleAddTodo]
        J --> K{检查executeIds}
        K -->|包含中文| L[UserService.getUserIdByName]
        L --> M[张三 → user_123]
        M --> N[构建TodoRequest]
        K -->|已是ID| N
        N --> O[TodoService.create]
        O --> P[返回todoId]
    end

    P --> Q[格式化响应<br/>"待办创建成功! 标题: 季度报告, ID: todo_456"]
```

这个流程清晰地展示了Java版本Agent的工作方式：

1. **Agent分析阶段**：处理器构建包含时间上下文和输出格式的Agent提示词，发送给LLM。LLM在一次调用中完成意图识别、参数提取和时间计算，返回结构化的JSON。

2. **工具执行阶段**：处理器解析JSON，根据action类型分发到对应的处理方法。在handleAddTodo中，代码检测到executeIds包含中文"张三"，调用UserService查询用户ID，最后调用TodoService完成待办创建。

整个过程只需要一次LLM调用，但实现了Go版本Agent多轮循环的效果。

### 3.6 审批处理器的Agent实现

审批处理器是另一个复杂的例子，它需要处理三种不同类型的审批：请假、补卡、外出。每种审批类型有不同的参数结构，Agent需要准确识别类型并提取对应的参数。

```java
@Override
public String handle(String userId, String userInput, String conversationId) {
    // Agent核心：使用LLM分析用户意图并提取参数
    String intentJson = analyzeIntent(userInput);
    JsonNode intent = objectMapper.readTree(intentJson);

    String action = intent.path("action").asText();
    JsonNode params = intent.path("parameters");

    // 根据操作类型调用相应的方法
    return switch (action) {
        case "add", "create", "submit" -> handleAddApproval(userId, params);
        case "find", "list", "query" -> handleFindApproval(userId, params);
        default -> "抱歉，我不确定您想对审批进行什么操作。";
    };
}
```

审批处理器的Agent提示词设计更加复杂，因为它需要包含业务规则的推断逻辑：

```java
String prompt = String.format("""
    An approval creation interface.

    User input: %s
    Current timestamp: %d
    Tomorrow start (00:00:00): %d
    Tomorrow end (23:59:59): %d

    CRITICAL TIME HANDLING RULES:
    1. For "明天请假一天" or similar full-day leave:
       - startTime MUST be %d (tomorrow 00:00:00)
       - endTime MUST be %d (tomorrow 23:59:59)
       - timeType MUST be 2 (Days)

    2. Leave type inference:
       - If reason contains "感冒" or "生病" → leaveType=3 (病假)
       - Otherwise → leaveType=1 (事假)

    For Leave Approval (type=2):
    - leaveType: int (1=事假, 2=调休, 3=病假, 4=年假, ...)
    - startTime: int64 (Unix timestamp)
    - endTime: int64 (Unix timestamp)
    - reason: string
    - timeType: int (1=小时, 2=天)

    For MakeCard Approval (type=3):
    - makeCardDate: int64 (Unix timestamp)
    - checkType: int (1=上班卡, 2=下班卡)
    - makeCardReason: string

    For GoOut Approval (type=4):
    - goOutStartTime: int64 (Unix timestamp)
    - goOutEndTime: int64 (Unix timestamp)
    - goOutReason: string
    ...
    """, userInput, currentTimestamp, tomorrowStartTs, tomorrowEndTs, ...);
```

这个提示词的关键设计是**业务规则的嵌入**。传统方式需要在代码中编写大量的if-else判断来推断请假类型，而这里直接在提示词中告诉LLM："如果原因包含'感冒'或'生病'，就是病假，否则是事假"。LLM会根据这个规则自动判断，代码只需要读取LLM返回的leaveType字段即可。

### 3.7 默认处理器的Agent实现

DefaultAIHandler是一个特殊的处理器，它不需要复杂的Agent分析，只是直接调用AIService进行普通的对话。这个处理器的作用是兜底，当用户的问题不属于任何专业领域时，比如闲聊、通用问答，就会交给它来处理。

```java
@Component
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
        // 直接调用基础AI服务进行对话，不需要Agent分析
        return aiService.chat(userId, userInput, conversationId);
    }
}
```

DefaultAIHandler会调用AIService.chat方法，这个方法会加载用户的对话历史，然后把历史记录和当前输入一起发送给LLM。这样即使是普通的闲聊，AI也能记住之前说过的话，保持对话的连贯性。

### 3.8 Java版本Agent与Go版本的对比

| 特性 | Go版本 (LangChain ReAct) | Java版本 (压缩式Agent) |
|-----|------------------------|---------------------|
| 执行模式 | 多轮"思考-行动-观察"循环 | 单次LLM调用 + 代码执行 |
| 工具调用 | Agent自主选择和调用工具 | 代码层顺序执行工具 |
| LLM调用次数 | 每轮循环调用一次 | 仅分析阶段调用一次 |
| 灵活性 | 高，能处理复杂多步骤任务 | 中等，依赖提示词设计 |
| 效率 | 较低，多次网络往返 | 高，减少LLM调用 |
| 实现复杂度 | 依赖框架，相对简单 | 无框架，需精心设计提示词 |
| 调试难度 | 有框架日志支持 | 需自己记录分析过程 |

Java版本的实现方式虽然没有Go版本那么"纯粹"的Agent模式，但在实际业务场景中，这种压缩式Agent已经足够使用。它的核心优势是效率高、依赖少、可控性强。对于大多数办公场景的任务（创建待办、发起审批、查询信息），用户的需求可以在一次LLM分析中完全理解，不需要多轮推理。

## 4. 工具系统设计

工具（Tool）是连接AI和业务系统的桥梁，它让AI从"能说"变成了"能做"。虽然Java版本没有像Go版本那样把工具抽象成独立的Tool类，但在处理器内部实现了同等的工具能力。

### 4.1 工具能力的实现方式

Java版本的工具能力主要有两种实现方式：

**方式一：提示词内嵌**

把工具的功能直接嵌入到Agent提示词中，让LLM在分析时就完成工具的工作。时间解析就是典型的例子，通过在提示词中注入时间上下文，LLM可以直接计算出时间戳，不需要单独调用时间解析工具。

**方式二：代码层实现**

在处理器的代码中实现工具逻辑，根据LLM返回的参数进行后处理。用户名转ID就是这种方式，代码检测参数中的用户名，调用UserService查询对应的ID。

### 4.2 时间解析能力

时间解析是AI助手最常用的工具能力之一。用户习惯用自然语言描述时间（"明天下午3点"、"下周五"、"3天后"），但系统需要的是Unix时间戳。

Go版本有独立的TimeParser工具，每次需要解析时间时都要调用LLM。Java版本通过提示词内嵌方式实现，在Agent分析时就完成时间计算：

```java
// 计算明天0点的时间戳
LocalDate tomorrow = LocalDate.now().plusDays(1);
long tomorrowMidnightTs = tomorrow.atStartOfDay()
    .atZone(ZoneId.systemDefault()).toEpochSecond();

String prompt = String.format("""
    ...
    Current Unix timestamp (seconds): %d
    Tomorrow midnight (00:00): %d

    Time calculation examples:
    - Tomorrow 9AM = %d + (9 * 3600) = %d
    - Tomorrow 2PM = %d + (14 * 3600) = %d

    Formula: tomorrow_midnight_timestamp + (hour * 3600) + (minute * 60)
    ...
    """, currentTimestamp, tomorrowMidnightTs, ...);
```

这种方式的优势是减少了LLM调用次数，提高了响应速度。LLM看到具体的时间戳和计算公式后，能够准确地把"明天下午3点"转换为正确的Unix时间戳。

### 4.3 用户查询能力

用户查询工具解决了一个常见问题：用户在对话中通常用人名，但系统需要用户ID。

Go版本的UserList工具会查询数据库返回匹配的用户列表。Java版本在代码层实现了同样的功能：

```java
// 判断是用户名还是用户ID
if (value.matches(".*[\\u4e00-\\u9fa5]+.*") || value.length() != 24) {
    // 是用户名，调用UserService转换
    String userIdByName = userService.getUserIdByName(value);
    if (userIdByName != null) {
        executeIds.add(userIdByName);
    }
} else {
    // 已经是ID，直接使用
    executeIds.add(value);
}
```

这个实现的巧妙之处在于它能自动判断输入是用户名还是用户ID。判断规则是：如果包含中文或长度不是24位（MongoDB ObjectId的长度），就认为是用户名。这样系统既能处理用户直接提供的ID，也能处理自然语言中的人名。

### 4.4 结构化输出解析

结构化输出是Agent与业务代码之间的桥梁。LLM返回JSON格式的分析结果，代码需要正确解析这些结果。

```java
// LLM可能返回带markdown代码块的JSON
String intentJson = analyzeIntent(userInput);

// 容错处理：提取JSON部分
if (content.contains("```json")) {
    int start = content.indexOf("```json") + 7;
    int end = content.indexOf("```", start);
    if (end > start) {
        return content.substring(start, end).trim();
    }
}

// 使用Jackson解析
JsonNode intent = objectMapper.readTree(intentJson);
String action = intent.path("action").asText();
JsonNode params = intent.path("parameters");
```

这里有一个重要的容错设计：LLM有时会返回带有markdown代码块的JSON（以```json开头），代码会自动提取其中的JSON部分。这种健壮的解析方式能处理LLM输出的各种格式变体。

## 5. 处理器执行机制

处理器是Agent设计的具体载体，每个处理器都是一个专门领域的"小Agent"，具备该领域所需的全部工具能力。

### 5.1 意图分析与参数提取

处理器内部的LLM调用承担了两个关键职责：理解用户想要做什么（意图分析），以及从自然语言中提取出业务系统需要的结构化参数（参数提取）。这两个任务通过一个精心设计的提示词来完成。

```mermaid
flowchart TB
    A[用户输入<br/>'帮我创建一个待办，明天下午3点前完成季度报告'] --> B[处理器Handler]

    subgraph 意图分析阶段
        B --> C[构建分析提示词]
        C --> D[注入时间上下文<br/>当前时间戳、明天0点时间戳]
        D --> E[注入输出格式规范<br/>ResponseSchema]
        E --> F[调用LLM]
    end

    F --> G[LLM返回结构化JSON]

    subgraph 参数解析
        G --> H["解析action: add"]
        G --> I["解析title: 季度报告"]
        G --> J["解析deadlineAt: 1699347600"]
        G --> K["解析executeIds: [当前用户]"]
    end

    subgraph 业务执行
        H --> L{根据action分发}
        L -->|add| M[handleAddTodo]
        L -->|query| N[handleFindTodo]
        M --> O[调用TodoService.create]
        O --> P[返回创建结果]
    end
```

从这个流程图可以看出，处理器的工作分为三个阶段。首先是意图分析阶段，处理器会构建一个包含时间上下文和输出格式规范的提示词，让LLM理解用户意图并返回结构化的JSON。然后是参数解析阶段，从LLM返回的JSON中提取出业务需要的各个字段。最后是业务执行阶段，根据解析出的action类型调用相应的Service方法。

## 6. 多会话记忆设计

记忆管理是AI助手体验的关键。如果AI不能记住之前说过的话，每次对话都像第一次见面，这种体验是很糟糕的。但是记忆管理也有很多技术挑战：如何隔离不同用户的记忆？如何控制记忆的长度？如何在记忆和性能之间取得平衡？

### 6.1 会话隔离机制

多会话隔离是记忆管理的第一个挑战。在一个多用户的系统中，每个会话都应该有自己独立的对话历史，用户A和AI聊的内容不应该影响到用户B。Java版本通过ConcurrentHashMap实现了这个隔离。

```mermaid
graph TB
    subgraph 用户请求层
        A[用户A请求] --> D[conversationId: conv_A]
        B[用户B请求] --> E[conversationId: conv_B]
        C[用户C请求] --> F[conversationId: conv_C]
    end

    subgraph AIServiceImpl
        G[conversationHistory<br/>ConcurrentHashMap]
    end

    D --> G
    E --> G
    F --> G

    subgraph 内存存储
        G --> H[conv_A: ArrayNode]
        G --> I[conv_B: ArrayNode]
        G --> J[conv_C: ArrayNode]
    end

    subgraph 消息格式
        H --> K["[{role:user,content:...},<br/>{role:assistant,content:...}]"]
    end
```

AIServiceImpl中的记忆管理实现如下：

```java
@Service
public class AIServiceImpl implements AIService {
    // 会话历史缓存（key是conversationId）
    private final Map<String, ArrayNode> conversationHistory = new ConcurrentHashMap<>();

    @Override
    public String chat(String userId, String message, String conversationId) {
        // 获取或创建会话历史
        ArrayNode messages = getOrCreateHistory(conversationId);

        // 添加用户消息
        ObjectNode userMessage = objectMapper.createObjectNode();
        userMessage.put("role", "user");
        userMessage.put("content", message);
        messages.add(userMessage);

        // 调用LLM API（带上完整的对话历史）
        String aiResponse = callLLMWithHistory(messages);

        // 添加AI响应到历史
        ObjectNode assistantMessage = objectMapper.createObjectNode();
        assistantMessage.put("role", "assistant");
        assistantMessage.put("content", aiResponse);
        messages.add(assistantMessage);

        // 保持历史记录在合理范围内
        if (messages.size() > 20) {
            trimHistory(conversationId, messages);
        }

        return aiResponse;
    }
}
```

这种设计的好处是简单而有效。每个会话的对话历史完全隔离，用户A说"我叫张三"，不会影响到用户B的对话。而且使用ConcurrentHashMap保证了在高并发场景下的数据安全。

### 6.2 历史记录初始化

当用户开始新对话时，系统会尝试从数据库加载该会话的历史记录，实现对话的持久化：

```java
private ArrayNode getOrCreateHistory(String conversationId) {
    return conversationHistory.computeIfAbsent(conversationId, k -> {
        ArrayNode history = objectMapper.createArrayNode();

        // 从数据库加载最近10条历史记录
        PageRequest pageRequest = PageRequest.of(0, 10,
            Sort.by(Sort.Direction.DESC, "sendTime"));

        List<ChatLog> chatLogs = chatLogRepository
            .findByConversationId(conversationId, pageRequest)
            .getContent();

        // 按时间顺序添加到history（从旧到新）
        for (int i = chatLogs.size() - 1; i >= 0; i--) {
            ChatLog log = chatLogs.get(i);
            ObjectNode message = objectMapper.createObjectNode();
            message.put("role", "user");
            message.put("content", log.getMsgContent());
            history.add(message);
        }

        return history;
    });
}
```

这段代码使用computeIfAbsent方法，确保每个会话只初始化一次。首次访问时会从MongoDB数据库加载最近的10条聊天记录，后续访问直接使用内存中的缓存。

### 6.3 滑动窗口策略

为了控制Token消耗和LLM上下文窗口限制，Java版本采用了简单的滑动窗口策略：保留最近的20条消息（约10轮对话），超出部分直接丢弃。

```java
// 保持历史记录在合理范围内（最多保留最近10轮对话）
if (messages.size() > 20) {
    ArrayNode trimmedMessages = objectMapper.createArrayNode();
    for (int i = messages.size() - 20; i < messages.size(); i++) {
        trimmedMessages.add(messages.get(i));
    }
    conversationHistory.put(conversationId, trimmedMessages);
}
```

这个策略简单直接，但有一个明显的缺点：超过20条的历史记录会被完全丢弃，可能导致重要的上下文信息丢失。对于大多数业务场景来说，10轮对话已经足够，但如果需要更长期的记忆，可以考虑实现摘要机制。

**【未实现功能】** 与Go版本相比，Java版本目前没有实现以下记忆管理特性：
- 摘要缓冲（Summary Buffer）策略：Go版本会对早期对话进行LLM摘要，保留关键信息的同时控制Token消耗
- 记忆输出过滤：Go版本会过滤掉技术格式（如JSON结构），只保留纯净的对话内容

## 7. 完整的对话流程

以一个实际的场景来展示完整的对话流程：用户说"我感冒了，明天请假一天"。

```mermaid
sequenceDiagram
    participant User as 用户
    participant WS as WebSocket
    participant Chat as ChatService
    participant Router as AIRouter
    participant LLM as DashScope LLM
    participant Approval as ApprovalAIHandler
    participant ApprovalSvc as ApprovalService
    participant DB as MongoDB

    User->>WS: "我感冒了，明天请假一天"
    WS->>Chat: handleAIChat(userId, content, conversationId)
    Chat->>Router: route(userId, content, conversationId)

    Note over Router: 路由决策阶段
    Router->>LLM: 路由提示词
    LLM-->>Router: {"destination": "approval"}

    Router->>Approval: handle(userId, content, conversationId)

    Note over Approval: 意图分析阶段
    Approval->>Approval: 构建提示词（注入时间上下文和业务规则）
    Approval->>LLM: 意图分析提示词
    Note over LLM: 根据业务规则推断：<br/>1. 包含"感冒" → leaveType=3(病假)<br/>2. "明天请假一天" → 全天请假
    LLM-->>Approval: {"action":"add","parameters":{"type":2,"leaveType":3,"startTime":xxx,"endTime":xxx,"timeType":2,"reason":"感冒了"}}

    Note over Approval: 业务执行阶段
    Approval->>Approval: 构建Leave对象
    Approval->>ApprovalSvc: create(ApprovalRequest)
    ApprovalSvc->>DB: 保存审批
    DB-->>ApprovalSvc: 审批ID
    ApprovalSvc-->>Approval: "approval_789"

    Approval-->>Router: "请假审批创建成功!\n审批ID: approval_789\n类型: 病假\n时间: 2024-01-15 00:00 至 2024-01-15 23:59"
    Router-->>Chat: 响应结果
    Chat-->>WS: 响应结果
    WS-->>User: 显示AI回复
```

这个流程展示了AI助手的智能化程度。用户只是简单地说"我感冒了，明天请假一天"，系统就能：自动识别这是审批请求（路由决策），判断出是病假（因为提到"感冒"），计算出正确的开始和结束时间（明天00:00到23:59），创建审批并返回友好的结果。

整个过程用户不需要知道系统内部的复杂逻辑，不需要选择审批类型，不需要填写起止时间，只需要用自然语言描述需求即可。这就是AI助手的核心价值。

## 8. 性能优化策略

在实际运行过程中，发现了一些性能瓶颈并做了相应的优化。

第一个优化点是LLM调用次数的控制。每次完整的请求需要两次LLM调用：路由决策和意图分析。优化方案是在路由决策时使用较低的temperature（0.1），让结果更加确定，减少重试次数。同时，如果用户的输入明确包含某些关键词（如"待办"、"请假"），可以考虑跳过路由决策直接分发。

第二个优化是提示词的精简。提示词的长度直接影响LLM的响应时间和Token消耗。我们在保证功能的前提下尽量精简表达，去掉冗余的说明。特别是时间计算示例，只保留最关键的几个，而不是列举所有可能的情况。

第三个优化是JSON解析的容错。LLM有时候会返回带有markdown代码块的JSON，有时候会返回纯JSON。代码中做了容错处理，能够正确解析两种格式：

```java
// 提取JSON部分
if (content.contains("```json")) {
    int start = content.indexOf("```json") + 7;
    int end = content.indexOf("```", start);
    if (end > start) {
        return content.substring(start, end).trim();
    }
}
return content;
```

## 9. 方案优势与不足

### 9.1 优势

架构的灵活性是这套方案最大的优势。基于Spring Boot的插件化设计让各个组件高度解耦，新增功能非常简单。比如要增加一个"日程管理"功能，只需要实现一个ScheduleAIHandler，在配置类里注册一下就行了，不需要改动路由器、记忆管理等核心组件。

轻量级实现是Java版本的另一个特点。没有引入LangChain等重量级框架，所有逻辑都是自己实现的，这意味着完全掌控每一个细节，调试和排查问题也更加方便。对于团队来说，不需要额外学习LangChain的API和概念，降低了技术门槛。

提示词工程的灵活性也是一大优势。由于不受框架约束，我们可以根据业务需求自由设计提示词，把业务规则、时间上下文、输出格式等全部整合在一起，让LLM在一次调用中完成复杂的任务。

### 9.2 不足

与Go版本使用LangChain的Agent相比，Java版本的主要差距在于多步骤任务的处理能力。Go版本的Agent可以在多轮循环中调用多个工具，根据中间结果动态调整执行策略。而Java版本是在单次LLM调用中完成所有分析，如果任务确实需要多个步骤（比如"查一下张三的待办，然后把最紧急的那个转给李四"），处理起来会比较困难。

工具的复用性也是一个问题。Go版本把TimeParser、UserList等抽象成独立的工具类，可以被不同的处理器复用。Java版本目前是把这些逻辑内嵌在各个处理器中，存在一定的代码重复。

### 9.3 后续优化方向

针对上述不足，后续可以考虑以下优化方向：

抽象出独立的工具层，定义统一的工具接口，把时间解析、用户查询等通用能力提取出来。这样不同的处理器可以共享这些基础能力，提高代码复用率。

对于复杂的多步骤任务，可以考虑在处理器内部实现简化版的循环机制：分析任务需要几个步骤，依次执行每个步骤，把中间结果传递给下一步。虽然不如LangChain的Agent灵活，但对于特定的业务场景已经足够。

实现摘要缓冲策略，当对话历史超过一定长度时，自动调用LLM对早期对话进行摘要。这样既能控制Token消耗，又能保留重要的上下文信息。

## 10. 总结

Java版本的AI助手聊天服务实现了一套完整的智能对话系统，包括智能路由、专业处理器、意图分析、参数提取和多会话记忆等核心能力。通过精心设计的提示词工程，让LLM在一次调用中完成复杂的任务理解和参数提取，避免了多轮循环的开销。

这套方案的核心价值在于：让用户可以用自然语言与系统交互，完成原本需要在多个界面操作的工作。用户只需要说"我感冒了，明天请假一天"，系统就会自动完成意图识别、类型推断、时间计算、审批创建等一系列操作，大大提升了办公效率。

从技术角度来看，这套方案展示了如何在不依赖LangChain等框架的情况下，通过提示词工程实现类似Agent的能力。关键的设计思想——智能路由、结构化输出、时间上下文注入、业务规则嵌入——都可以在其他项目中复用。
