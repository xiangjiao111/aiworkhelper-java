package com.aiwork.helper.dto.request;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 审批列表请求
 * 对应Go版本: internal/domain/domain.go ApprovalListReq
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ApprovalListRequest {

    /**
     * 用户ID
     */
    private String userId;

    /**
     * 审批类型
     */
    private Integer type;

    /**
     * 页码
     */
    private Integer page;

    /**
     * 每页数量
     */
    private Integer count;
}