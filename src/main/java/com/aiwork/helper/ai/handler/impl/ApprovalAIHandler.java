package com.aiwork.helper.ai.handler.impl;

import com.aiwork.helper.ai.handler.AIHandler;
import com.aiwork.helper.config.DashScopeProperties;
import com.aiwork.helper.dto.request.ApprovalListRequest;
import com.aiwork.helper.dto.request.ApprovalRequest;
import com.aiwork.helper.dto.response.ApprovalListResponse;
import com.aiwork.helper.entity.embedded.GoOut;
import com.aiwork.helper.entity.embedded.Leave;
import com.aiwork.helper.entity.embedded.MakeCard;
import com.aiwork.helper.entity.enums.ApprovalStatus;
import com.aiwork.helper.entity.enums.ApprovalType;
import com.aiwork.helper.service.ApprovalService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

/**
 * 审批AI处理器
 * 对应Go版本: internal/logic/chatinternal/approvalhandle.go ApprovalHandle
 *
 * 处理审批相关的AI请求,如创建审批、查询审批等
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ApprovalAIHandler implements AIHandler {

    private final ApprovalService approvalService;
    private final DashScopeProperties dashScopeProperties;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate = new RestTemplate();

    @Override
    public String getName() {
        return "approval";
    }

    @Override
    public String getDescription() {
        return "suitable for approval processing, such as leave approval, make card approval, go out approval creation and query. " +
                "Use when user wants to: create/submit approval (请假/补卡/外出审批), query/find approvals, " +
                "or asks about '审批', '请假', '补卡', '外出' related operations";
    }

    @Override
    public String handle(String userId, String userInput, String conversationId) {
        log.info("Approval处理器处理请求: userId={}, input={}", userId, userInput);

        try {
            // 使用LLM分析用户意图并提取参数
            String intentJson = analyzeIntent(userInput);
            JsonNode intent = objectMapper.readTree(intentJson);

            String action = intent.path("action").asText();
            JsonNode params = intent.path("parameters");

            log.info("识别的操作: action={}, params={}", action, params);

            // 根据操作类型调用相应的Service方法
            return switch (action) {
                case "add", "create", "submit" -> handleAddApproval(userId, params);
                case "find", "list", "query" -> handleFindApproval(userId, params);
                default -> "抱歉,我不确定您想对审批进行什么操作。您可以说'创建审批'、'查询审批'等。";
            };

        } catch (Exception e) {
            log.error("Approval处理失败: userId={}, input={}", userId, userInput, e);
            return "抱歉,处理审批请求时发生错误: " + e.getMessage();
        }
    }

    /**
     * 使用LLM分析用户意图并提取参数
     * 对应Go版本: approvaladd.go ResponseSchema + Description
     * 严格保证效果和Go版本一致
     */
    private String analyzeIntent(String userInput) throws Exception {
        long currentTimestamp = System.currentTimeMillis() / 1000;

        // 计算明天0点和23:59:59的���间戳
        java.time.LocalDate tomorrow = java.time.LocalDate.now().plusDays(1);
        java.time.LocalDateTime tomorrowStart = tomorrow.atStartOfDay();
        java.time.LocalDateTime tomorrowEnd = tomorrow.atTime(23, 59, 59);
        long tomorrowStartTs = tomorrowStart.atZone(java.time.ZoneId.systemDefault()).toEpochSecond();
        long tomorrowEndTs = tomorrowEnd.atZone(java.time.ZoneId.systemDefault()).toEpochSecond();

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
                   - Example: "我感冒了，明天请假一天" → {type:2, leaveType:3, startTime:%d, endTime:%d, timeType:2, reason:"感冒了"}

                2. Leave type inference:
                   - If reason contains "感冒" or "生病" → leaveType=3 (病假)
                   - Otherwise → leaveType=1 (事假)

                3. Reason extraction:
                   - Extract ONLY the actual reason from user input
                   - "我感冒了" → reason="感冒了"
                   - "明天请假一天" without explicit reason → reason="请假"

                For Leave Approval (type=2), required fields:
                - leaveType: int (1=事假, 2=调休, 3=病假, 4=年假, 5=产假, 6=陪产假, 7=婚假, 8=丧假, 9=哺乳假)
                - startTime: int64 (Unix timestamp)
                - endTime: int64 (Unix timestamp)
                - reason: string
                - timeType: int (1=小时, 2=天)

                For MakeCard Approval (type=3), required fields:
                - makeCardDate: int64 (Unix timestamp)
                - checkType: int (1=上班卡, 2=下班卡)
                - makeCardReason: string

                For GoOut Approval (type=4), required fields:
                - goOutStartTime: int64 (Unix timestamp)
                - goOutEndTime: int64 (Unix timestamp)
                - goOutReason: string

                Return JSON format:
                {
                  "action": "add|find",
                  "parameters": {
                    "type": int,
                    "leaveType": int,
                    "startTime": int64,
                    "endTime": int64,
                    "reason": string,
                    "timeType": int,
                    "makeCardDate": int64,
                    "checkType": int,
                    "makeCardReason": string,
                    "goOutStartTime": int64,
                    "goOutEndTime": int64,
                    "goOutReason": string
                  }
                }

                Keep Chinese output.
                Return JSON only, no markdown.
                """,
                userInput,
                currentTimestamp,
                tomorrowStartTs,
                tomorrowEndTs,
                tomorrowStartTs,
                tomorrowEndTs,
                tomorrowStartTs,
                tomorrowEndTs);

        return callLLM(prompt);
    }

    /**
     * 调用LLM API
     */
    private String callLLM(String prompt) throws Exception {
        ObjectNode requestBody = objectMapper.createObjectNode();
        requestBody.put("model", dashScopeProperties.getChat().getModel());

        ObjectNode message = objectMapper.createObjectNode();
        message.put("role", "user");
        message.put("content", prompt);

        requestBody.putArray("messages").add(message);
        requestBody.put("temperature", 0.1);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Authorization", "Bearer " + dashScopeProperties.getApiKey());

        HttpEntity<String> request = new HttpEntity<>(
                objectMapper.writeValueAsString(requestBody), headers);

        String url = dashScopeProperties.getBaseUrl() + "/chat/completions";
        ResponseEntity<String> response = restTemplate.postForEntity(url, request, String.class);

        JsonNode responseJson = objectMapper.readTree(response.getBody());
        String content = responseJson
                .path("choices")
                .path(0)
                .path("message")
                .path("content")
                .asText();

        // 提取JSON部分
        if (content.contains("```json")) {
            int start = content.indexOf("```json") + 7;
            int end = content.indexOf("```", start);
            if (end > start) {
                return content.substring(start, end).trim();
            }
        }

        return content;
    }

    /**
     * 处理创建审批
     * 对应Go版本: approvaladd.go Call方法
     */
    private String handleAddApproval(String userId, JsonNode params) {
        try {
            // Go版本的字段名是"type"
            int approvalType = params.path("type").asInt(0);

            if (approvalType == 0) {
                return "请指定审批类型: 请假(2)、补卡(3)或外出(4)";
            }

            ApprovalRequest request = new ApprovalRequest();
            request.setType(approvalType);

            // 根据审批类型设置不同的参数
            switch (approvalType) {
                case 2 -> { // 请假审批
                    Leave leave = buildLeaveData(params);
                    request.setLeave(leave);

                    String approvalId = approvalService.create(request);
                    return String.format("请假审批创建成功!\n审批ID: %s\n类型: %s\n时间: %s 至 %s",
                            approvalId,
                            getLeaveTypeName(leave.getType()),
                            formatTimestamp(leave.getStartTime()),
                            formatTimestamp(leave.getEndTime()));
                }
                case 3 -> { // 补卡审批
                    MakeCard makeCard = buildMakeCardData(params);
                    request.setMakeCard(makeCard);

                    String approvalId = approvalService.create(request);
                    return String.format("补卡审批创建成功!\n审批ID: %s\n补卡时间: %s\n类型: %s",
                            approvalId,
                            formatTimestamp(makeCard.getDate()),
                            makeCard.getCheckType() == 1 ? "上班卡" : "下班卡");
                }
                case 4 -> { // 外出审批
                    GoOut goOut = buildGoOutData(params);
                    request.setGoOut(goOut);

                    String approvalId = approvalService.create(request);
                    return String.format("外出审批创建成功!\n审批ID: %s\n时间: %s 至 %s\n原因: %s",
                            approvalId,
                            formatTimestamp(goOut.getStartTime()),
                            formatTimestamp(goOut.getEndTime()),
                            goOut.getReason());
                }
                default -> {
                    return "不支持的审批类型: " + approvalType;
                }
            }

        } catch (Exception e) {
            log.error("创建审批失败", e);
            return "创建审批失败: " + e.getMessage();
        }
    }

    /**
     * 构建请假数据
     * 对应Go版本: createLeaveApproval 提取数据的逻辑
     */
    private Leave buildLeaveData(JsonNode params) {
        Leave leave = new Leave();
        // 字段名与Go版本ResponseSchema保持一致
        leave.setType(params.path("leaveType").asInt(1));
        leave.setStartTime(params.path("startTime").asLong());
        leave.setEndTime(params.path("endTime").asLong());
        leave.setTimeType(params.path("timeType").asInt(2));
        leave.setReason(params.path("reason").asText(""));
        return leave;
    }

    /**
     * 构建补卡数据
     * 对应Go版本: createMakeCardApproval 提取数据的逻辑
     */
    private MakeCard buildMakeCardData(JsonNode params) {
        MakeCard makeCard = new MakeCard();
        // AI返回makeCardDate和checkType字段
        makeCard.setDate(params.path("makeCardDate").asLong());
        makeCard.setCheckType(params.path("checkType").asInt(2));
        makeCard.setReason(params.path("makeCardReason").asText(""));
        return makeCard;
    }

    /**
     * 构建外出数据
     * 对应Go版本: createGoOutApproval 提取数据的逻辑
     */
    private GoOut buildGoOutData(JsonNode params) {
        GoOut goOut = new GoOut();
        // AI返回goOutStartTime, goOutEndTime, goOutReason字段
        goOut.setStartTime(params.path("goOutStartTime").asLong());
        goOut.setEndTime(params.path("goOutEndTime").asLong());
        goOut.setReason(params.path("goOutReason").asText(""));
        return goOut;
    }

    /**
     * 处理查询审批
     */
    private String handleFindApproval(String userId, JsonNode params) {
        try {
            // 构建查询请求
            ApprovalListRequest listRequest = new ApprovalListRequest();
            listRequest.setType(1); // 1=我提交的
            listRequest.setPage(1);
            listRequest.setCount(10);

            // 查询用户提交的审批列表
            ApprovalListResponse listResponse = approvalService.list(listRequest);

            if (listResponse.getData() == null || listResponse.getData().isEmpty()) {
                return "您当前没有审批记录。";
            }

            var approvals = listResponse.getData();

            // 格式化输出审批列表
            StringBuilder result = new StringBuilder("您的审批记录:\n\n");
            int index = 1;
            for (var approval : approvals) {
                result.append(String.format("%d. %s\n", index++,
                        ApprovalType.fromValue(approval.getType()).getDescription()));
                result.append(String.format("   状态: %s\n",
                        ApprovalStatus.fromValue(approval.getStatus()).getDescription()));
                result.append(String.format("   创建时间: %s\n",
                        formatTimestamp(approval.getCreateAt())));

                // 根据类型显示详细信息
                if (approval.getLeave() != null) {
                    Leave leave = approval.getLeave();
                    result.append(String.format("   请假类型: %s\n", getLeaveTypeName(leave.getType())));
                    result.append(String.format("   时间: %s 至 %s\n",
                            formatTimestamp(leave.getStartTime()),
                            formatTimestamp(leave.getEndTime())));
                }
                result.append("\n");
            }

            return result.toString();

        } catch (Exception e) {
            log.error("查询审批失败", e);
            return "查询审批失败: " + e.getMessage();
        }
    }

    /**
     * 获取请假类型名称
     */
    private String getLeaveTypeName(Integer type) {
        if (type == null) return "未知";
        return switch (type) {
            case 1 -> "事假";
            case 2 -> "调休";
            case 3 -> "病假";
            case 4 -> "年假";
            case 5 -> "产假";
            case 6 -> "陪产假";
            case 7 -> "婚假";
            case 8 -> "丧假";
            case 9 -> "哺乳假";
            default -> "其他";
        };
    }

    /**
     * 格式化时间戳
     */
    private String formatTimestamp(Long timestamp) {
        if (timestamp == null || timestamp == 0) {
            return "未设置";
        }
        long millis = timestamp * 1000L;
        java.time.Instant instant = java.time.Instant.ofEpochMilli(millis);
        java.time.LocalDateTime dateTime = java.time.LocalDateTime.ofInstant(
                instant, java.time.ZoneId.systemDefault());
        return dateTime.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
    }

    /**
     * 格式化时间戳 (Integer版本)
     */
    private String formatTimestamp(Integer timestamp) {
        if (timestamp == null || timestamp == 0) {
            return "未设置";
        }
        return formatTimestamp((long) timestamp);
    }
}
