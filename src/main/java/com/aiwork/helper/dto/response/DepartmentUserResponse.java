package com.aiwork.helper.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 部门用户响应
 * 对应Go版本: internal/domain/domain.go DepartmentUser
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DepartmentUserResponse {

    /**
     * 关联ID
     */
    private String id;

    /**
     * 用户ID
     */
    private String userId;

    /**
     * 部门ID
     */
    private String depId;

    /**
     * 用户姓名
     */
    private String userName;
}