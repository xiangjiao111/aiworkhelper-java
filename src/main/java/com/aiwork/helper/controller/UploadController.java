package com.aiwork.helper.controller;

import com.aiwork.helper.common.Result;
import com.aiwork.helper.dto.response.FileResponse;
import com.aiwork.helper.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

/**
 * 文件上传控制器
 * 对应Go版本: internal/handler/api/upload.go
 */
@Slf4j
@RestController
@RequestMapping("/v1/upload")
@RequiredArgsConstructor
public class UploadController {

    @Value("${upload.savePath:upload/}")
    private String savePath;

    @Value("${server.host:http://localhost:8888}")
    private String host;

    /**
     * 单文件上传
     * 对应Go: POST /v1/upload/file
     *
     * @param file 上传的文件
     * @param chat 可选参数，如果指定则将文件信息写入聊天记忆
     */
    @PostMapping("/file")
    public Result<FileResponse> uploadFile(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "chat", required = false) String chat) {

        if (file.isEmpty()) {
            throw new BusinessException("上传文件不能为空");
        }

        try {
            // 确保上传目录存在
            Path uploadDir = Paths.get(savePath);
            if (!Files.exists(uploadDir)) {
                Files.createDirectories(uploadDir);
            }

            // 获取原始文件名和扩展名
            String originalFilename = file.getOriginalFilename();
            String extension = "";
            if (originalFilename != null && originalFilename.contains(".")) {
                extension = originalFilename.substring(originalFilename.lastIndexOf("."));
            }

            // 生成唯一文件名（使用UUID代替Go的ksuid）
            String filename = UUID.randomUUID().toString().replace("-", "") + extension;

            // 保存文件
            Path targetPath = uploadDir.resolve(filename);
            Files.copy(file.getInputStream(), targetPath, StandardCopyOption.REPLACE_EXISTING);

            log.info("file upload success: {}", filename);

            // 构建响应
            FileResponse response = FileResponse.builder()
                    .host(host)
                    .file(savePath + filename)
                    .filename(filename)
                    .build();

            // TODO: 如果指定了chat参数，将文件信息写入AI聊天记忆
            // 这个功能需要在实现ChatService后完成
            if (chat != null && !chat.isEmpty()) {
                log.info("file upload with chat context: {}", chat);
                // chatService.addFileToMemory(response);
            }

            return Result.ok(response);

        } catch (IOException e) {
            log.error("file upload failed", e);
            throw new BusinessException("文件上传失败: " + e.getMessage());
        }
    }

    /**
     * 多文件上传
     * 对应Go: POST /v1/upload/multiplefiles
     *
     * @param files 上传的文件数组
     */
    @PostMapping("/multiplefiles")
    public Result<Void> uploadMultipleFiles(@RequestParam("files") MultipartFile[] files) {
        // TODO: 实现多文件上传功能
        throw new BusinessException("多文件上传功能暂未实现");
    }
}
