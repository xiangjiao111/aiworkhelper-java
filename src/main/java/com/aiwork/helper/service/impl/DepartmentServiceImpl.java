package com.aiwork.helper.service.impl;

import com.aiwork.helper.dto.request.*;
import com.aiwork.helper.dto.response.DepartmentResponse;
import com.aiwork.helper.dto.response.DepartmentTreeResponse;
import com.aiwork.helper.dto.response.DepartmentUserResponse;
import com.aiwork.helper.entity.Department;
import com.aiwork.helper.entity.DepartmentUser;
import com.aiwork.helper.entity.User;
import com.aiwork.helper.exception.BusinessException;
import com.aiwork.helper.repository.DepartmentRepository;
import com.aiwork.helper.repository.DepartmentUserRepository;
import com.aiwork.helper.repository.UserRepository;
import com.aiwork.helper.service.DepartmentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 部门服务实现
 * 对应Go版本: internal/logic/department.go
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DepartmentServiceImpl implements DepartmentService {

    private final DepartmentRepository departmentRepository;
    private final DepartmentUserRepository departmentUserRepository;
    private final UserRepository userRepository;

    @Override
    public DepartmentTreeResponse soa() {
        // 获取所有部门
        List<Department> allDepartments = departmentRepository.findAll();

        // 收集所有负责人ID
        Set<String> leaderIds = allDepartments.stream()
                .map(Department::getLeaderId)
                .filter(id -> id != null && !id.isEmpty())
                .collect(Collectors.toSet());

        // 批量查询所有负责人信息
        Map<String, String> leaderMap = new HashMap<>();
        if (!leaderIds.isEmpty()) {
            List<User> leaders = userRepository.findByIdIn(new ArrayList<>(leaderIds));
            leaderMap = leaders.stream()
                    .collect(Collectors.toMap(User::getId, User::getName));
        }

        // 查询所有部门用户关联
        List<DepartmentUser> allDepUsers = departmentUserRepository.findAll();

        // 收集所有用户ID
        Set<String> allUserIds = allDepUsers.stream()
                .map(DepartmentUser::getUserId)
                .collect(Collectors.toSet());

        // 批量查询所有用户信息
        Map<String, String> userMap = new HashMap<>();
        if (!allUserIds.isEmpty()) {
            List<User> users = userRepository.findByIdIn(new ArrayList<>(allUserIds));
            userMap = users.stream()
                    .collect(Collectors.toMap(User::getId, User::getName));
        }

        // 统计每个部门的用户数量和用户列表
        Map<String, Long> depUserCountMap = new HashMap<>();
        Map<String, List<DepartmentUserResponse>> depUsersMap = new HashMap<>();

        final Map<String, String> finalUserMap = userMap;
        for (DepartmentUser depUser : allDepUsers) {
            depUserCountMap.merge(depUser.getDepId(), 1L, Long::sum);

            String userName = finalUserMap.get(depUser.getUserId());
            DepartmentUserResponse userResp = DepartmentUserResponse.builder()
                    .id(depUser.getId())
                    .userId(depUser.getUserId())
                    .depId(depUser.getDepId())
                    .userName(userName != null ? userName : "")
                    .build();

            depUsersMap.computeIfAbsent(depUser.getDepId(), k -> new ArrayList<>()).add(userResp);
        }

        // 按父路径分组部门
        Map<String, List<DepartmentResponse>> groupDep = new HashMap<>();
        List<DepartmentResponse> rootDep = new ArrayList<>();

        final Map<String, String> finalLeaderMap = leaderMap;
        for (Department dep : allDepartments) {
            DepartmentResponse depResp = buildDepartmentResponse(dep);

            // 填充负责人名称
            if (finalLeaderMap.containsKey(dep.getLeaderId())) {
                depResp.setLeader(finalLeaderMap.get(dep.getLeaderId()));
            }

            // 填充部门成员数量
            depResp.setCount(depUserCountMap.getOrDefault(dep.getId(), 0L));

            // 填充部门用户列表
            depResp.setUsers(depUsersMap.getOrDefault(dep.getId(), new ArrayList<>()));

            if (dep.getParentPath() == null || dep.getParentPath().isEmpty()) {
                // 根部门
                rootDep.add(depResp);
            } else {
                // 子部门
                groupDep.computeIfAbsent(dep.getParentPath(), k -> new ArrayList<>()).add(depResp);
            }
        }

        // 构建部门树
        buildTree(rootDep, groupDep);

        return DepartmentTreeResponse.builder()
                .child(rootDep)
                .build();
    }

    @Override
    public DepartmentResponse info(String id) {
        Department department = departmentRepository.findById(id)
                .orElseThrow(() -> new BusinessException("部门不存在"));

        User leader = userRepository.findById(department.getLeaderId())
                .orElseThrow(() -> new BusinessException("部门负责人不存在"));

        DepartmentResponse response = buildDepartmentResponse(department);
        response.setLeader(leader.getName());

        return response;
    }

    @Override
    public void create(DepartmentRequest request) {
        // 检查部门名称是否已存在
        Department existingDep = departmentRepository.findByName(request.getName());
        if (existingDep != null) {
            throw new BusinessException("已存在该部门");
        }

        // 构建父路径
        String parentPath = "";
        if (request.getParentId() != null && !request.getParentId().isEmpty()) {
            Department parentDep = departmentRepository.findById(request.getParentId())
                    .orElseThrow(() -> new BusinessException("父部门不存在"));
            parentPath = buildParentPath(parentDep.getParentPath(), request.getParentId());
        }

        // 创建部门
        long currentTime = System.currentTimeMillis() / 1000;
        Department department = new Department();
        department.setName(request.getName());
        department.setParentId(request.getParentId());
        department.setParentPath(parentPath);
        department.setLevel(request.getLevel() != null ? request.getLevel() : 0);
        department.setLeaderId(request.getLeaderId());
        department.setCount(1L); // 创建时默认有1个成员（负责人）
        department.setCreateAt(currentTime);

        Department saved = departmentRepository.save(department);
        log.info("create department success, id: {}", saved.getId());

        // 将负责人添加到部门（会级联到所有父部门）
        addDepartmentUser(AddDepartmentUserRequest.builder()
                .depId(saved.getId())
                .userId(request.getLeaderId())
                .build());
    }

    @Override
    public void edit(DepartmentRequest request) {
        if (request.getId() == null || request.getId().isEmpty()) {
            throw new BusinessException("部门ID不能为空");
        }

        Department department = departmentRepository.findById(request.getId())
                .orElseThrow(() -> new BusinessException("部门不存在"));

        // 检查新名称是否重复
        Department existingDep = departmentRepository.findByName(request.getName());
        if (existingDep != null && !existingDep.getId().equals(request.getId())) {
            throw new BusinessException("已存在该部门");
        }

        department.setName(request.getName());
        department.setParentId(request.getParentId());
        department.setLevel(request.getLevel() != null ? request.getLevel() : department.getLevel());
        department.setLeaderId(request.getLeaderId());

        departmentRepository.save(department);
        log.info("edit department success, id: {}", request.getId());
    }

    @Override
    public void delete(String id) {
        Department department = departmentRepository.findById(id)
                .orElse(null);

        if (department == null) {
            // 部门不存在，视为删除成功
            return;
        }

        // 查找部门下的用户
        List<DepartmentUser> depUsers = departmentUserRepository.findByDepId(id);

        if (depUsers.isEmpty()) {
            // 部门下没有用户，可以直接删除
            departmentRepository.deleteById(id);
            log.info("delete department success, id: {}", id);
            return;
        }

        // 检查是否只���负责人
        if (depUsers.size() > 1 ||
                !depUsers.get(0).getUserId().equals(department.getLeaderId())) {
            throw new BusinessException("该部门下还存在用户，不能删除该部门");
        }

        // 只有负责人，可以删除
        departmentRepository.deleteById(id);
        log.info("delete department success, id: {}", id);
    }

    @Override
    public void setDepartmentUsers(SetDepartmentUsersRequest request) {
        // 验证部门是否存在
        Department department = departmentRepository.findById(request.getDepId())
                .orElseThrow(() -> new BusinessException("部门不存在"));

        // 先删除该部门的所有用户关联
        departmentUserRepository.deleteByDepId(request.getDepId());

        // 批量插入新的用户关联
        if (request.getUserIds() != null && !request.getUserIds().isEmpty()) {
            List<DepartmentUser> depUsers = request.getUserIds().stream()
                    .map(userId -> {
                        DepartmentUser depUser = new DepartmentUser();
                        depUser.setDepId(request.getDepId());
                        depUser.setUserId(userId);
                        return depUser;
                    })
                    .collect(Collectors.toList());

            departmentUserRepository.saveAll(depUsers);
        }

        // 更新部门的count字段
        department.setCount((long) request.getUserIds().size());
        departmentRepository.save(department);

        log.info("set department users success, depId: {}, userCount: {}",
                request.getDepId(), request.getUserIds().size());
    }

    @Override
    public void addDepartmentUser(AddDepartmentUserRequest request) {
        // 验证部门是否存在
        Department department = departmentRepository.findById(request.getDepId())
                .orElseThrow(() -> new BusinessException("部门不存在"));

        // 验证用户是否存在
        userRepository.findById(request.getUserId())
                .orElseThrow(() -> new BusinessException("用户不存在"));

        // 检查用户是否已在该部门
        List<DepartmentUser> depUsers = departmentUserRepository.findByDepId(request.getDepId());
        for (DepartmentUser du : depUsers) {
            if (du.getUserId().equals(request.getUserId())) {
                throw new BusinessException("该用户已在此部门中");
            }
        }

        // 1. 添加用户到当前部门
        DepartmentUser depUser = new DepartmentUser();
        depUser.setDepId(request.getDepId());
        depUser.setUserId(request.getUserId());
        departmentUserRepository.save(depUser);

        // 2. 如果有上级部门，将用户也添加到所有上级部门
        if (department.getParentPath() != null && !department.getParentPath().isEmpty()) {
            List<String> parentIds = parseParentPath(department.getParentPath());

            for (String parentId : parentIds) {
                // 检查用户是否已在上级部门中
                List<DepartmentUser> parentDepUsers = departmentUserRepository.findByDepId(parentId);
                boolean exists = parentDepUsers.stream()
                        .anyMatch(pdu -> pdu.getUserId().equals(request.getUserId()));

                // 如果不存在则添加
                if (!exists) {
                    DepartmentUser parentDepUser = new DepartmentUser();
                    parentDepUser.setDepId(parentId);
                    parentDepUser.setUserId(request.getUserId());
                    departmentUserRepository.save(parentDepUser);
                }
            }
        }

        log.info("add department user success, depId: {}, userId: {}",
                request.getDepId(), request.getUserId());
    }

    @Override
    public void removeDepartmentUser(RemoveDepartmentUserRequest request) {
        // 验证部门是否存在
        Department department = departmentRepository.findById(request.getDepId())
                .orElseThrow(() -> new BusinessException("部门不存在"));

        // 不能删除部门负责人
        if (request.getUserId().equals(department.getLeaderId())) {
            throw new BusinessException("不能删除部门负责人");
        }

        // 查找用户在该部门的关联记录
        List<DepartmentUser> depUsers = departmentUserRepository.findByDepId(request.getDepId());
        DepartmentUser targetDepUser = null;
        for (DepartmentUser du : depUsers) {
            if (du.getUserId().equals(request.getUserId())) {
                targetDepUser = du;
                break;
            }
        }

        if (targetDepUser == null) {
            throw new BusinessException("该用户不在此部门中");
        }

        // 1. 删除用户与当前部门的关联
        departmentUserRepository.deleteById(targetDepUser.getId());

        // 2. 如果有上级部门，将用户也从所有上级部门中删除
        if (department.getParentPath() != null && !department.getParentPath().isEmpty()) {
            List<String> parentIds = parseParentPath(department.getParentPath());

            for (String parentId : parentIds) {
                // 查找该用户在上级部门的关联记录
                List<DepartmentUser> parentDepUsers = departmentUserRepository.findByDepId(parentId);
                for (DepartmentUser pdu : parentDepUsers) {
                    if (pdu.getUserId().equals(request.getUserId())) {
                        departmentUserRepository.deleteById(pdu.getId());
                        break;
                    }
                }
            }
        }

        log.info("remove department user success, depId: {}, userId: {}",
                request.getDepId(), request.getUserId());
    }

    @Override
    public DepartmentResponse departmentUserInfo(String userId) {
        // 根据用户ID查找用户所属的部门关联
        List<DepartmentUser> depUsers = departmentUserRepository.findByUserId(userId);
        if (depUsers == null || depUsers.isEmpty()) {
            throw new BusinessException("用户未关联任何部门");
        }
        DepartmentUser depUser = depUsers.get(0);

        // 根据部门ID查找部门信息
        Department department = departmentRepository.findById(depUser.getDepId())
                .orElseThrow(() -> new BusinessException("用户关联的部门不存在"));

        // 如果是根部门，直接返回
        if (department.getParentPath() == null || department.getParentPath().isEmpty()) {
            return buildDepartmentResponse(department);
        }

        // 解析父路径，获取所有上级部门ID
        List<String> parentIds = parseParentPath(department.getParentPath());
        List<Department> parentDeps = departmentRepository.findByIdIn(parentIds);
        Map<String, Department> depMap = parentDeps.stream()
                .collect(Collectors.toMap(Department::getId, d -> d));

        // 构建完整的部门层级结构
        DepartmentResponse root = null;
        DepartmentResponse node = null;

        for (String id : parentIds) {
            Department dep = depMap.get(id);
            if (dep == null) {
                continue;
            }

            if (root == null) {
                // 第一个父部门作为根节点
                root = buildDepartmentResponse(dep);
                node = root;
                continue;
            }

            // 构建层级关系
            DepartmentResponse tmp = buildDepartmentResponse(dep);
            if (node.getChild() == null) {
                node.setChild(new ArrayList<>());
            }
            node.getChild().add(tmp);
            node = tmp;
        }

        // 将用户直接关联的部门添加为最后一级
        if (node != null) {
            if (node.getChild() == null) {
                node.setChild(new ArrayList<>());
            }
            node.getChild().add(buildDepartmentResponse(department));
        }

        return root;
    }

    /**
     * 递归构建部门树结构
     */
    private void buildTree(List<DepartmentResponse> rootDep,
                           Map<String, List<DepartmentResponse>> groupDep) {
        for (DepartmentResponse dep : rootDep) {
            String path = buildParentPath(dep.getParentPath(), dep.getId());

            List<DepartmentResponse> children = groupDep.get(path);
            if (children != null && !children.isEmpty()) {
                buildTree(children, groupDep);
                dep.setChild(children);
            }
        }
    }

    /**
     * 构建父路径
     */
    private String buildParentPath(String parentPath, String id) {
        if (parentPath == null || parentPath.isEmpty()) {
            return id;
        }
        return parentPath + "," + id;
    }

    /**
     * 解析父路径
     */
    private List<String> parseParentPath(String parentPath) {
        if (parentPath == null || parentPath.isEmpty()) {
            return new ArrayList<>();
        }
        return Arrays.stream(parentPath.split(","))
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toList());
    }

    /**
     * 构建部门响应对象
     */
    private DepartmentResponse buildDepartmentResponse(Department department) {
        return DepartmentResponse.builder()
                .id(department.getId())
                .name(department.getName())
                .parentId(department.getParentId())
                .parentPath(department.getParentPath())
                .level(department.getLevel())
                .leaderId(department.getLeaderId())
                .count(department.getCount())
                .build();
    }
}