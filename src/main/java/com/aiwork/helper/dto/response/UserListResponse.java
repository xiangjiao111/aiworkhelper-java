package com.aiwork.helper.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 用户列表响应
 * 对应Go版本: internal/domain/domain.go UserListResp
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserListResponse {

    /**
     * 总记录数
     */
    private Long count;

    /**
     * 用户列表
     */
    private List<UserResponse> data;
}
