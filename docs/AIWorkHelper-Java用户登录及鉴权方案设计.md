# AIWorkHelper-Java 用户登录及鉴权方案设计

## 方案概述

在企业级应用开发中，用户认证和授权是最基础也是最重要的安全保障。AIWorkHelper-Java作为一个企业办公辅助系统，需要在保证安全性的同时，兼顾用户体验和系统的可扩展性。我们选择了JWT（JSON Web Token）作为认证方案的核心，结合Spring Security框架构建了一套完整的认证授权体系。

这套方案的设计思路是：用户通过用户名密码登录后，系统生成一个JWT Token返回给客户端，客户端在后续的每个请求中携带这个Token。服务端通过验证Token的签名和有效期来确认用户身份，而无需在服务端存储Session状态。这种无状态的设计使得系统可以很容易地进行水平扩展，多个服务实例可以独立工作，无需共享Session存储。

整个鉴权体系需要处理两种不同的通信协议：HTTP RESTful API和WebSocket长连接。HTTP请求的认证相对简单，通过请求头携带Token即可；而WebSocket的认证需要在握手阶段就完成验证，因为WebSocket协议本身不支持在消息层面携带认证信息。针对这两种场景，我们设计了统一的Token验证机制，但在Token的传递方式上做了适配。

```mermaid
graph TB
    subgraph "认证架构总览"
        A[客户端] -->|1. 登录请求| B[UserController]
        B -->|2. 验证凭证| C[UserService]
        C -->|3. 查询用户| D[(MongoDB)]
        C -->|4. 验证密码| E[BCryptPasswordEncoder]
        C -->|5. 生成Token| F[JwtTokenProvider]
        F -->|6. 返回Token| A

        A -->|7. HTTP请求<br/>Bearer Token| G[JwtAuthenticationFilter]
        G -->|8. 验证Token| F
        G -->|9. 设置认证| H[SecurityContext]
        H -->|10. 访问资源| I[业务Controller]

        A -->|11. WebSocket连接<br/>Token参数| J[WebSocketHandshakeInterceptor]
        J -->|12. 验证Token| F
        J -->|13. 握手成功| K[ChatWebSocketHandler]

        style F fill:#ffe1e1
        style E fill:#e1f5ff
        style H fill:#d4edda
    end
```

## JWT Token机制

### Token的结构设计

JWT是一种开放标准（RFC 7519），它定义了一种紧凑且自包含的方式，用于在各方之间作为JSON对象安全地传输信息。在我们的实现中，JWT Token由三部分组成：Header（头部）、Payload（负载）和Signature（签名），这三部分通过`.`连接成一个完整的字符串。

Header部分声明了Token的类型（JWT）和签名算法（HS256）。Payload部分存储了实际的用户信息，我们在这里放置了三个关键字段：`aiworkhelper`字段存储用户ID，这是我们自定义的标识键名；`iat`（issued at）表示Token的签发时间；`exp`（expiration）表示Token的过期时间。Signature部分是对前两部分的签名，用于验证Token在传输过程中没有被篡改。

在`JwtTokenProvider`类中，我们封装了Token的生成和验证逻辑。使用的是JJWT库，这是一个功能强大的Java JWT处理库，它提供了流式API，让Token的生成非常简洁。我们选择HS256（HMAC SHA256）作为签名算法，这是一种对称加密算法，使用同一个密钥进行签名和验证。虽然非对称算法（如RS256）在某些场景下更安全，但考虑到我们的服务是单体应用，密钥不需要在多个服务间共享，HS256的性能更好，足以满足安全需求。

```java
// Token生成的核心逻辑
public String generateToken(String userId) {
    Date now = new Date();
    Date expiryDate = new Date(now.getTime() + jwtProperties.getExpire() * 1000);

    Map<String, Object> claims = new HashMap<>();
    claims.put(IDENTIFY, userId);  // 用户标识

    return Jwts.builder()
            .claims(claims)
            .issuedAt(now)              // 签发时间
            .expiration(expiryDate)      // 过期时间
            .signWith(secretKey, Jwts.SIG.HS256)
            .compact();
}
```

### Token的生命周期管理

Token的有效期是一个需要仔细权衡的参数。设置太短，用户需要频繁重新登录，体验不好；设置太长，一旦Token泄露，风险窗口期就很长。我们设置的过期时间是100天（8640000秒），这对于企业内部的办公系统来说是合理的。员工通常会长期使用同一个设备访问系统，不希望每天都重新登录；同时100天的有效期也意味着即使Token泄露，最多100天后就会自动失效。

在生产环境中，我们可以考虑实施Token刷新机制：生成一个短期的Access Token（比如2小时）和一个长期的Refresh Token（比如30天）。Access Token用于日常的API访问，Refresh Token用于在Access Token过期时换取新的Token。这样既保证了安全性，又提升了用户体验。不过在当前版本中，为了简化实现，我们采用了单Token的方案。

Token的验证发生在每个请求到达时。`JwtTokenProvider`的`validateToken`方法会检查Token的签名是否正确、是否已过期、格式是否合法等。JJWT库在解析Token时会自动进行这些验证，如果发现任何问题都会抛出相应的异常。我们捕获这些异常并记录日志，帮助运维人员诊断问题。

```mermaid
sequenceDiagram
    participant Client as 客户端
    participant Provider as JwtTokenProvider
    participant Config as JwtProperties
    participant JWT as JJWT库

    Note over Client,JWT: Token生成流程

    Client->>Provider: generateToken(userId)
    Provider->>Config: 获取密钥和过期时间
    Config-->>Provider: secret, expire

    Provider->>Provider: 构建Claims<br/>{aiworkhelper: userId}
    Provider->>Provider: 计算过期时间<br/>now + expire

    Provider->>JWT: Jwts.builder()<br/>.claims(claims)<br/>.issuedAt(now)<br/>.expiration(expiryDate)<br/>.signWith(secretKey)
    JWT->>JWT: 生成Header<br/>{alg: HS256, typ: JWT}
    JWT->>JWT: Base64编码Header和Payload
    JWT->>JWT: 使用HS256签名
    JWT-->>Provider: base64(header).base64(payload).signature

    Provider-->>Client: JWT Token字符串

    Note over Client,JWT: Token验证流程

    Client->>Provider: validateToken(token)
    Provider->>JWT: Jwts.parser()<br/>.verifyWith(secretKey)<br/>.parseSignedClaims(token)

    JWT->>JWT: Base64解码Header和Payload
    JWT->>JWT: 验证签名

    alt 签名有效
        JWT->>JWT: 检查过期时间
        alt 未过期
            JWT-->>Provider: Claims对象
            Provider-->>Client: true (有效)
        else 已过期
            JWT-->>Provider: ExpiredJwtException
            Provider-->>Client: false (已过期)
        end
    else 签名无效
        JWT-->>Provider: SecurityException
        Provider-->>Client: false (签名错误)
    end
```

### 密钥管理

JWT的安全性很大程度上取决于密钥的保密性。在`JwtProperties`配置类中，我们从`application.yml`读取密钥配置。当前的密钥是硬编码在配置文件中的，这在开发和测试环境可以接受，但在生产环境中，密钥应该通过环境变量或密钥管理服务（如HashiCorp Vault）来提供，避免将敏感信息提交到代码仓库。

密钥的长度也有要求。HS256算法要求密钥至少256位（32字节），JJWT库在初始化`SecretKey`时会验证这个长度。我们使用`Keys.hmacShaKeyFor`方法将配置的字符串密钥转换成`SecretKey`对象，这个转换在应用启动时通过`@PostConstruct`注解的`init`方法完成，确保在处理任何请求之前密钥已经准备好。

```java
@PostConstruct
public void init() {
    // 将配置的密钥字符串转换为SecretKey对象
    this.secretKey = Keys.hmacShaKeyFor(
        jwtProperties.getSecret().getBytes(StandardCharsets.UTF_8)
    );
}
```

## 用户登录流程

### 登录请求处理

用户登录的入口是`UserController`的`login`方法，这是一个POST接口，路径为`/v1/user/login`。客户端提交包含用户名和密码的JSON请求体，Controller使用`@Valid`注解触发Spring的参数校验，确保用户名和密码不为空。

请求到达`UserServiceImpl`的`login`方法后，首先根据用户名查询数据库。我们为User实体的`name`字段建立了唯一索引，保证用户名不重复，所以这个查询要么返回唯一的用户，要么返回空。如果查询不到用户，抛出"用户不存在"的业务异常；如果找到了用户，接下来验证密码。

密码验证使用`BCryptPasswordEncoder`。BCrypt是一种单向哈希算法，专门为密码存储设计，它有两个重要特性：第一，每次哈希同一个密码会产生不同的结果，因为内部使用了随机盐（salt）；第二，它的计算成本可以调节，随着硬件性能提升，可以增加计算轮数来抵御暴力破解。我们调用`passwordEncoder.matches`方法，它会将用户输入的明文密码进行BCrypt哈希，然后与数据库中存储的哈希值比较。如果密码不匹配，抛出"密码错误"的业务异常。

验证通过后，调用`JwtTokenProvider`生成Token，同时计算Token的过期时间戳。这两个值连同用户ID和用户名一起封装到`LoginResponse`对象中返回给客户端。客户端收到响应后，会将Token保存到本地存储（LocalStorage或SessionStorage），在后续的每个API请求中，通过`Authorization`请求头携带这个Token。

```mermaid
sequenceDiagram
    participant Client as 前端客户端
    participant Controller as UserController
    participant Service as UserServiceImpl
    participant Repo as UserRepository
    participant Encoder as BCryptPasswordEncoder
    participant JWT as JwtTokenProvider
    participant Mongo as MongoDB

    Client->>Controller: POST /v1/user/login<br/>{name: "admin", password: "123456"}

    Controller->>Controller: @Valid 参数校验
    Controller->>Service: login(request)

    Service->>Repo: findByName("admin")
    Repo->>Mongo: db.user.findOne({name: "admin"})
    Mongo-->>Repo: User文档
    Repo-->>Service: Optional<User>

    alt 用户不存在
        Service-->>Controller: BusinessException("用户不存在")
        Controller-->>Client: 400 错误响应
    else 用户存在
        Service->>Encoder: matches("123456", hashedPassword)
        Encoder->>Encoder: BCrypt.checkpw()
        Encoder-->>Service: boolean

        alt 密码错误
            Service-->>Controller: BusinessException("密码错误")
            Controller-->>Client: 400 错误响应
        else 密码正确
            Service->>JWT: generateToken(userId)
            JWT->>JWT: 构建JWT Token
            JWT-->>Service: token字符串

            Service->>JWT: getExpirationTime()
            JWT-->>Service: expireTimestamp

            Service->>Service: 构建LoginResponse
            Service-->>Controller: LoginResponse{<br/>  id, name,<br/>  token,<br/>  accessExpire<br/>}

            Controller-->>Client: 200 成功响应<br/>返回Token

            Client->>Client: 保存Token到LocalStorage
        end
    end
```

### 密码安全策略

在用户创建和密码修改场景中，我们都使用了BCrypt进行密码加密。`BCryptPasswordEncoder`是Spring Security提供的实现，它在底层使用了BCrypt库，默认的强度参数是10，意味着进行2^10次哈希迭代。这个强度在当前硬件条件下，加密一个密码大约需要几十毫秒，既能抵御暴力破解，又不会对性能造成明显影响。

系统初始化时，我们创建了一个默认的管理员账户，用户名是`root`，密码是`123456`。这个密码的BCrypt哈希值是硬编码在代码中的，避免每次启动都重新计算。在实际部署时，应该在首次登录后强制管理员修改密码，提升安全性。

用户修改密码的接口`/v1/user/password`需要提供原密码和新密码。我们首先验证原密码是否正确，这是一个重要的安全措施，防止攻击者在获取到用户Token后直接修改密码锁定账户。验证通过后，新密码同样经过BCrypt加密后存储到数据库。

```java
// 密码加密示例
public void create(UserRequest request) {
    String password = StringUtils.hasText(request.getPassword()) ?
            request.getPassword() : "123456";

    User user = new User();
    user.setPassword(passwordEncoder.encode(password));  // BCrypt加密
    // ... 其他字段设置

    userRepository.save(user);
}
```

### 登录状态管理

与传统的Session-Cookie方案不同，JWT方案下服务端不维护登录状态。每个Token都是自包含的，服务端通过验证Token的签名和有效期来判断用户是否登录。这种无状态设计带来的好处是显而易见的：服务器不需要分配内存存储Session，不需要担心Session同步问题，可以很容易地进行水平扩展。

但无状态也意味着我们失去了一些控制能力。比如，如果用户的Token泄露了，在Token过期之前，我们无法主动使其失效。要实现Token撤销功能，需要引入一个Token黑名单，将被撤销的Token存储到Redis中，在验证Token时额外检查黑名单。这在某种程度上又引入了状态，所以需要在安全性和架构简洁性之间权衡。

另一个需要考虑的场景是用户注销。当用户主动登出时，客户端应该删除本地存储的Token。虽然服务端没有Session需要销毁，但从安全角度，我们可以提供一个注销接口���将该Token加入黑名单，防止Token在客户端删除后仍被滥用。

## HTTP API认证机制

### 认证过滤器

Spring Security的核心是过滤器链（Filter Chain），每个HTTP请求都会经过一系列过滤器的处理。我们实现的`JwtAuthenticationFilter`就是这条链上的一环，它继承自`OncePerRequestFilter`，确保每个请求只被处理一次。

这个过滤器的职责非常明确：从请求中提取JWT Token，验证Token的有效性，如果有效就将用户身份信息设置到Spring Security的上下文中。具体来说，`doFilterInternal`方法首先调用`getJwtFromRequest`从`Authorization`请求头中提取Token。HTTP标准规定Bearer Token的格式是`Authorization: Bearer <token>`，所以我们需要去掉前面的`Bearer `前缀，提取出纯粹的Token字符串。

提取到Token后，调用`JwtTokenProvider.validateToken`进行验证。如果验证通过，接下来从Token中解析出用户ID，然后创建一个`UsernamePasswordAuthenticationToken`对象。这个类是Spring Security的认证凭证类，虽然名字里有"UsernamePassword"，但实际上它可以携带任何形式的认证信息。我们把用户ID作为`principal`（主体）传入，`credentials`（凭证）设为null，因为认证已经完成，不需要再保存密码等敏感信息。

创建好认证对象后，将其设置到`SecurityContextHolder`中。Spring Security会将这个上下文绑定到当前线程，所以在请求处理的任何环节，都可以通过`SecurityContextHolder.getContext().getAuthentication()`获取当前用户信息。此外，我们还将用户ID和Token作为请求属性（Request Attribute）保存，这样在Controller或Service层可以通过`HttpServletRequest`直接获取，不依赖Spring Security的API。

```java
// 过滤器核心逻辑
protected void doFilterInternal(HttpServletRequest request,
                                HttpServletResponse response,
                                FilterChain filterChain) {
    try {
        // 1. 提取Token
        String jwt = getJwtFromRequest(request);

        // 2. 验证Token
        if (StringUtils.hasText(jwt) && jwtTokenProvider.validateToken(jwt)) {
            // 3. 获取用户ID
            String userId = jwtTokenProvider.getUserIdFromToken(jwt);

            // 4. 创建认证对象
            UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(
                    userId,
                    null,
                    new ArrayList<>()
                );

            // 5. 设置到Security上下文
            SecurityContextHolder.getContext().setAuthentication(authentication);

            // 6. 保存为请求属性
            request.setAttribute(JwtTokenProvider.IDENTIFY, userId);
            request.setAttribute(JwtTokenProvider.AUTHORIZATION, jwt);
        }
    } catch (Exception e) {
        log.error("Could not set user authentication in security context", e);
    }

    // 7. 继续过滤器链
    filterChain.doFilter(request, response);
}
```

### Security配置

`SecurityConfig`是Spring Security的配置类，它定义了整个安全策略。首先，我们禁用了CSRF保护。CSRF（跨站请求伪造）防护是针对基于Cookie的认证方案的，因为浏览器会自动在跨域请求中携带Cookie。但我们使用的是JWT，Token存储在LocalStorage中，需要JavaScript显式地添加到请求头，浏览器不会自动携带，所以CSRF攻击不适用。禁用CSRF可以简化前端的请求处理。

其次，配置了CORS（跨域资源共享）。在前后端分离的架构中，前端和后端通常部署在不同的域名或端口，浏览器的同源策略会阻止跨域请求。我们通过`CorsConfigurationSource`配置允许所有来源的跨域请求，这在开发环境很方便，但在生产环境应该限制为具体的前端域名，避免被恶意网站利用。

然后，设置Session管理策略为`STATELESS`（无状态）。默认情况下，Spring Security会创建Session来存储认证信息，但我们使用JWT，不需要Session。设置为无状态后，Spring Security不会创建Session，也不会将认证信息存入Session，完全依赖我们的`JwtAuthenticationFilter`来处理认证。

最重要的是授权规则的配置。我们使用`authorizeHttpRequests`定义哪些URL需要认证，哪些可以匿名访问。登录接口`/v1/user/login`必须允许匿名访问，否则用户无法登录；WebSocket连接`/ws/**`也设置为允许访问，因为WebSocket的认证是在握手拦截器中处理的，而不是在Security过滤器链中；健康检查接口`/actuator/**`也开放访问，方便运维监控。除了这��特殊路径，所有其他请求都需要认证，即`anyRequest().authenticated()`。

最后，将我们的`JwtAuthenticationFilter`添加到过滤器链中，并指定它在`UsernamePasswordAuthenticationFilter`之前执行。`UsernamePasswordAuthenticationFilter`是Spring Security默认的表单登录过滤器，虽然我们不使用它，但它在过滤器链中的位置是明确的，作为参考点可以确保我们的过滤器在合适的位置执行。

```mermaid
graph LR
    subgraph "Spring Security过滤器链"
        A[请求] --> B[CorsFilter]
        B --> C[CsrfFilter<br/>已禁用]
        C --> D[JwtAuthenticationFilter<br/>我们的过滤器]
        D --> E[UsernamePasswordAuthenticationFilter<br/>默认表单登录]
        E --> F[AuthorizationFilter<br/>权限检查]
        F --> G[Controller]
    end

    subgraph "授权规则"
        H["permitAll: /v1/user/login"]
        I["permitAll: /ws/**"]
        J["permitAll: /actuator/**"]
        K["authenticated: 其他请求"]
    end

    D -.->|验证Token| N[JwtTokenProvider]
    D -.->|设置认证| O[SecurityContext]

    style D fill:#ffe1e1
```

### 安全上下文的使用

在业务代码中获取当前登录用户信息是一个高频操作。我们封装了`SecurityUtils`工具类，提供静态方法`getCurrentUserId()`。这个方法首先尝试从`SecurityContextHolder`获取认证信息，如果存在且`principal`是字符串类型（我们存储的用户ID），就直接返回；如果SecurityContext中没有，作为备选方案，从Request Attribute中获取。

这种双重获取机制保证了兼容性。大多数情况下，我们都是通过Spring Security的标准API获取用户信息，这是推荐的方式；但在某些特殊场景，比如在Filter中、或者在非HTTP请求线程中，SecurityContext可能不可用，这时可以回退到Request Attribute。

在Service层，很多方法需要知道当前操作用户。比如`TodoServiceImpl.create`方法中，如果请求没有指定执行人，默认就是当前用户。我们通过`SecurityUtils.getCurrentUserId()`获取用户ID，如果返回null，说明用户未登录（虽然理论上不应该发生，因为过滤器会拦截），抛出业务异常提示用户未登录。

```java
@Override
public String create(TodoRequest request) {
    // 获取当前登录用户ID
    String currentUserId = SecurityUtils.getCurrentUserId();
    if (currentUserId == null) {
        throw new BusinessException("用户未登录");
    }

    // 如果没有指定执行人，默认为当前用户
    if (request.getExecuteIds() == null || request.getExecuteIds().isEmpty()) {
        UserTodo userTodo = new UserTodo();
        userTodo.setUserId(currentUserId);
        executes.add(userTodo);
    }

    // ... 创建待办逻辑
}
```

## WebSocket连接认证

### 握手阶段的Token验证

WebSocket协议的认证是一个特殊挑战。不同于HTTP请求，WebSocket是一个持久连接，连接建立后，客户端和服务器可以双向推送消息。认证必须在连接建立时（握手阶段）完成，因为WebSocket协议本身没有提供在消息层面携带认证信息的标准机制。

我们实现的`WebSocketHandshakeInterceptor`就是在握手阶段工作的。它实现了Spring的`HandshakeInterceptor`接口，有两个核心方法：`beforeHandshake`在握手请求到达时执行，`afterHandshake`在握手完成后执行。认证逻辑放在`beforeHandshake`中，如果这个方法返回false，握手会被拒绝，连接不会建立。

Token的传递方式需要特别设计。理想情况下，我们希望像HTTP请求一样，通过请求头传递Token。WebSocket握手请求本质上是一个HTTP升级请求，所以是可以携带自定义请求头的。我们定义了一个`websocket`请求头，客户端在建立连接时，将JWT Token放在这个头中。服务端的拦截器首先尝试从`websocket`头获取Token。

但浏览器的WebSocket API在某些情况下不支持自定义请求头（这取决于浏览器实现），所以我们提供了一个备选方案：通过URL查询参数传递Token。客户端可以这样建立连接：`ws://host:port/ws/chat?token=<jwt_token>`。拦截器在请求头中找不到Token时，会尝试从URL参数`token`中获取。

获取到Token后，调用`JwtTokenProvider.validateToken`进行验证。验证逻辑与HTTP请求完全一致，确保Token签名正确且未过期。验证通过后，从Token中提取用户ID，并将用户ID和Token存储到WebSocket会话的attributes中。这个attributes是一个Map，可以在整个WebSocket会话生命周期内访问，后续在消息处理时可以获取用户ID，知道是哪个用户发送的消息。

```java
@Override
public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Map<String, Object> attributes) {
    try {
        String token = null;

        if (request instanceof ServletServerHttpRequest) {
            ServletServerHttpRequest servletRequest = (ServletServerHttpRequest) request;

            // 优先从请求头获取
            token = servletRequest.getServletRequest().getHeader("websocket");

            // 备选方案：从URL参数获取
            if (token == null || token.isEmpty()) {
                token = servletRequest.getServletRequest().getParameter("token");
            }
        }

        // 没有Token，拒绝连接
        if (token == null || token.isEmpty()) {
            log.warn("WebSocket连接被拒绝: 没有提供Token");
            return false;
        }

        // 验证Token
        if (!jwtTokenProvider.validateToken(token)) {
            log.warn("WebSocket连接被拒绝: Token无效");
            return false;
        }

        // 提取用户ID
        String userId = jwtTokenProvider.getUserIdFromToken(token);

        // 存储到会话属性
        attributes.put("userId", userId);
        attributes.put("token", token);

        return true;  // 允许握手

    } catch (Exception e) {
        log.error("WebSocket握手失败", e);
        return false;
    }
}
```

### 连接生命周期管理

WebSocket连接建立后，`ChatWebSocketHandler`会管理这个连接的整个生命周期。在`afterConnectionEstablished`方法中，我们从会话属性中获取握手阶段保存的用户ID，然后将这个WebSocket会话注册到连接管理器中。

连接管理器维护了两个ConcurrentHashMap：`uidToSession`记录用户ID到WebSocket会话的映射，`sessionToUid`记录反向映射。当需要向某个用户推送消息时，通过用户ID在`uidToSession`中找到对应的WebSocket会话，然后调用`sendMessage`发送消息。

我们实现了单设备登录策略：如果一个用户已经有WebSocket连接，当他在另一个设备或浏览器标签页建立新连接时，旧连接会被关闭。这在`afterConnectionEstablished`中实现，检查`uidToSession`是否已经存在该用户的连接，如果存在就关闭旧连接，然后注册新连接。这样可以避免同一个用户的多个连接同时接收消息，简化了消息推送的逻辑。

当用户关闭浏览器或网络断开时，WebSocket连接会断开，触发`afterConnectionClosed`方法。我们在这里清理连接管理器中的记录，避免内存泄漏。这种清理是必要的，因为如果不移除断开的连接，`uidToSession`会越来越大，而且尝试向已关闭的会话发送消息会抛出异常。

```mermaid
sequenceDiagram
    participant Client as 前端客户端
    participant Interceptor as WebSocketHandshakeInterceptor
    participant JWT as JwtTokenProvider
    participant Handler as ChatWebSocketHandler
    participant Manager as 连接管理器

    Note over Client,Manager: WebSocket认证流程

    Client->>Interceptor: WebSocket握手请求<br/>ws://host/ws/chat?token=xxx

    Interceptor->>Interceptor: 从Header或URL提取Token

    Interceptor->>JWT: validateToken(token)
    JWT->>JWT: 验证签名和过期时间

    alt Token无效
        JWT-->>Interceptor: false
        Interceptor-->>Client: 403 握手失败
    else Token有效
        JWT-->>Interceptor: true
        Interceptor->>JWT: getUserIdFromToken(token)
        JWT-->>Interceptor: userId

        Interceptor->>Interceptor: attributes.put("userId", userId)
        Interceptor-->>Handler: 握手成功

        Handler->>Handler: afterConnectionEstablished(session)
        Handler->>Handler: 从attributes获取userId

        Handler->>Manager: 检查旧连接

        alt 存在旧连接
            Manager-->>Handler: oldSession
            Handler->>Handler: oldSession.close()
        end

        Handler->>Manager: uidToSession.put(userId, session)
        Handler->>Manager: sessionToUid.put(sessionId, userId)

        Handler-->>Client: 连接建立成功

        Note over Client,Manager: 消息通信

        Client->>Handler: 发送消息
        Handler->>Handler: 从session获取userId
        Handler->>Handler: 处理业务逻辑
        Handler-->>Client: 推送响应

        Note over Client,Manager: 连接断开

        Client->>Handler: 关闭连接
        Handler->>Handler: afterConnectionClosed(session)
        Handler->>Manager: uidToSession.remove(userId)
        Handler->>Manager: sessionToUid.remove(sessionId)
    end
```

### 消息级别的用户识别

连接建立后，客户端发送的每条消息都需要知道是哪个用户发的。在`ChatWebSocketHandler.handleTextMessage`方法中，我们通过`session.getAttributes().get("userId")`获取用户ID。这个ID是握手阶段存储的，保证了整个会���期间用户身份的一致性。

获取用户ID后，将消息内容和用户ID一起传递给AI服务进行处理。AI服务可能需要查询该用户的待办、审批等数据，所以用户ID是必需的上下文信息。处理完成后，生成的响应通过同一个WebSocket连接推送回客户端。

这种设计的优势在于，消息处理逻辑不需要关心认证，它可以假设用户ID总是可信的。认证的复杂性被封装在握手阶段，业务逻辑得以简化。同时，如果Token在会话期间过期，因为我们设置的过期时间很长（100天），这种情况极少发生，即使发生了，用户重新登录建立新连接即可。

## 配置与部署

### 配置项说明

JWT相关的配置集中在`application.yml`文件中，通过Spring Boot的配置属性绑定机制，映射到`JwtProperties`类。主要有两个配置项：

`jwt.secret`是签名密钥，这是JWT安全性的核心。密钥必须足够长且随机，至少256位。在生产环境部署时，强烈建议通过环境变量或配置中心来提供这个密钥，而不是硬编码在配置文件中。环境变量的方式是：在启动应用时设置`JWT_SECRET`环境变量，然后在配置文件中引用`${JWT_SECRET}`。

`jwt.expire`是Token过期时间，单位是秒。当前设置为8640000秒，即100天。这个时间可以根据业务需求调整，办公系统可以设置长一些，面向公众的应用应该设置短一些。如果实施了Token刷新机制，Access Token的过期时间可以设置为几小时，Refresh Token设置为几周。

Spring Security的配置大部分在代码中完成，`SecurityConfig`类使用了Java配置方式，这是Spring Security 3.x推荐的做法。相比XML配置，Java配置更加类型安全，IDE的代码补全和重构支持也更好。

```yaml
# application.yml
jwt:
  secret: ${JWT_SECRET:kuangbiao.camps}  # 优先从环境变量读取
  expire: 8640000  # 100天

# 生产环境通过环境变量提供密钥
# export JWT_SECRET=<生成的随机256位密钥>
# java -jar aiworkhelper.jar
```

### 安全性加固建议

虽然我们的认证方案在基础层面是安全的，但在生产环境部署时，还有一些加固措施可以考虑：

首先，启用HTTPS。JWT Token如果在HTTP传输中被截获，攻击者可以冒充用户。HTTPS通过TLS加密保护传输过程，防止中间人攻击。在Nginx或API网关层配置TLS证书，强制所有请求使用HTTPS。

其次，实施Token黑名单。当用户注销或修改密码后，应该将旧Token加入黑名单，即使它还没过期。黑名单可以用Redis实现，以Token的签名部分作为key，过期时间设置为Token原本的过期时间。在验证Token时，先检查是否在黑名单中，如果是则拒绝请求。

再次，限制Token的使用范围。可以在Token的Claims中加入IP地址或User-Agent，验证时检查这些信息是否匹配。这样即使Token泄露，攻击者在不同的网络环境或设备上也无法使用。不过这种绑定也有代价，如果用户的IP经常变化（比如移动网络），可能导致频繁重新登录。

另外，监控异常登录行为。记录每次登录的时间、IP、设备等信息，如果检测到异常（比如短时间内从不同国家登录），触发二次验证或锁定账户。这需要额外的日志收集和分析系统支持。

最后，定期轮换密钥。虽然密钥泄露的风险较低，但作为纵深防御策略，可以定期（比如每季度）更换JWT签名密钥。轮换时需要支持双密钥验证：新密钥用于生成Token，旧密钥在一个过渡期内仍可验证Token，避免用户大量掉线。

### 多实例部署考虑

JWT的无状态特性使得多实例部署非常简单。每个实例都使用相同的密钥，就可以验证任何实例生成的Token。在Nginx或Kubernetes等负载均衡器后面部署多个实例，请求可以随意分发到任何实例，不需要Session亲和性（Sticky Session）。

但WebSocket的多实例部署稍微复杂一些。WebSocket是有状态的，用户的连接固定在某个实例上。如果需要向某个用户推送消息，但他的连接不在当前实例上，就需要跨实例通信。常见的解决方案是使用消息队列（如Redis Pub/Sub或RabbitMQ）：每个实例订阅一个主题，当需要推送消息时，发布到消息队列，所有实例都会收到，由持有目标用户连接的实例负责实际推送。

在Kubernetes环境中，可以使用Service的负载均衡机制。对于HTTP请求，使用默认的轮询或最少连接策略；对于WebSocket，可以配置基于IP的会话亲和性，确保同一用户的连接总是路由到同一个Pod。不过这种方案在Pod扩缩容时可能导致连接断开，需要客户端实现自动重连。

## 总结与展望

AIWorkHelper-Java的登录鉴权方案采用了成熟的JWT技术，结合Spring Security框架，构建了一套完整且灵活的认证授权体系。通过无状态的Token机制，我们实现了易于扩展的认证方案；通过统一的Token验证逻辑，同时支持了HTTP和WebSocket两种通信协议；通过BCrypt密码加密和严格的Token签名验证，保障了系统的安全性。

这套方案的核心优势在于简洁性和扩展性。对于当前的业务规模，单Token方案足以满足需求，避免了过度设计；同时预留了扩展空间，可以很容易地加入Token刷新、黑名单、细粒度权限控制等高级特性。

未来如果系统演进为微服务架构，JWT的无状态特性会更加凸显优势。各个微服务可以独立验证Token，不需要调用中心化的认证服务；可以引入API网关统一处理认证，将Token中的用户信息通过内部请求头传递给下游服务。

在权限管理方面，当前的实现还比较基础，只区分了普通用户和管理员。未来可以引入RBAC（基于角色的访问控制），在Token的Claims中加入角色和权限信息，Spring Security的`@PreAuthorize`注解可以很方便地实现方法级别的权限控制。也可以考虑ABAC（基于属性的访问控制），支持更灵活的权限策略。

总的来说，这套登录鉴权方案既满足了当前需求，又为未来的扩展留下了充足的空间，体现了务实和前瞻的工程思想。
