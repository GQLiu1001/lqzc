package com.lqzc.controller;

import com.lqzc.common.Result;
import com.lqzc.common.req.ChunkUploadInitReq;
import com.lqzc.common.resp.AssetUploadResp;
import com.lqzc.common.resp.ChunkUploadInitResp;
import com.lqzc.common.resp.ChunkUploadUrlResp;
import com.lqzc.service.AssetUploadService;
import com.lqzc.service.impl.AssetUploadServiceImpl;
import com.lqzc.utils.UserContextHolder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Tag(name = "瓷砖高清素材去重上传与分片断点续传")
@RestController
@RequestMapping("/upload")
@RequiredArgsConstructor
public class FileUploadController {

    private final AssetUploadService assetUploadService;

    /**
     * 兼容原有后台商品图片上传入口，底层自动升级为 SHA-256 内容哈希秒传去重与 CAS 落盘。
     */
    @Operation(summary = "商品主图去重上传（兼容旧接口）")
    @PostMapping("/image")
    public ResponseEntity<?> uploadImage(@RequestParam("file") MultipartFile file,
                                         @RequestParam("itemId") Long itemId) {
        if (file == null || file.isEmpty()) {
            return ResponseEntity.badRequest().body("请选择一个文件进行上传");
        }
        Long uploaderId = UserContextHolder.getUserId();
        AssetUploadResp asset = assetUploadService.uploadSingleAsset(
                file, itemId, AssetUploadServiceImpl.ASSET_TYPE_MAIN_IMAGE, uploaderId);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("url", asset.getUrl());
        response.put("asset_id", asset.getAssetId());
        response.put("file_hash", asset.getFileHash());
        response.put("fast_upload", asset.getFastUpload());
        response.put("reference_count", asset.getReferenceCount());
        return ResponseEntity.ok(response);
    }

    @Operation(summary = "上传前内容哈希秒传预检")
    @GetMapping("/check")
    public Result<AssetUploadResp> checkFastUpload(
            @Parameter(description = "完整文件 SHA-256") @RequestParam String fileHash,
            @Parameter(description = "完整文件字节大小") @RequestParam Long fileSize) {
        return Result.success(assetUploadService.checkFastUpload(fileHash, fileSize));
    }

    @Operation(summary = "单文件高清素材去重上传")
    @PostMapping("/asset")
    public Result<AssetUploadResp> uploadAsset(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "itemId", required = false) Long itemId,
            @RequestParam(value = "assetType", defaultValue = "1") Integer assetType) {
        Long uploaderId = UserContextHolder.getUserId();
        return Result.success(assetUploadService.uploadSingleAsset(file, itemId, assetType, uploaderId));
    }

    @Operation(summary = "初始化或恢复大文件分片断点续传")
    @PostMapping("/multipart/init")
    public Result<ChunkUploadInitResp> initMultipart(@RequestBody ChunkUploadInitReq req) {
        Long uploaderId = UserContextHolder.getUserId();
        return Result.success(assetUploadService.initMultipartUpload(req, uploaderId));
    }

    @Operation(summary = "生成分片直传预签名 PUT URL")
    @GetMapping("/multipart/{uploadId}/part-url")
    public Result<ChunkUploadUrlResp> createPartUrl(
            @PathVariable String uploadId,
            @RequestParam Integer chunkIndex) {
        Long uploaderId = UserContextHolder.getUserId();
        return Result.success(assetUploadService.createChunkUploadUrl(uploadId, chunkIndex, uploaderId));
    }

    @Operation(summary = "服务端代理上传单个分片")
    @PutMapping("/multipart/{uploadId}/part/{chunkIndex}")
    public Result<Map<String, Object>> uploadPart(
            @PathVariable String uploadId,
            @PathVariable Integer chunkIndex,
            @RequestParam("file") MultipartFile chunkFile) {
        Long uploaderId = UserContextHolder.getUserId();
        String etag = assetUploadService.uploadChunkPart(uploadId, chunkIndex, chunkFile, uploaderId);
        return Result.success(Map.of("upload_id", uploadId, "chunk_index", chunkIndex, "etag", etag));
    }

    @Operation(summary = "查询分片断点续传进度（已成功落盘的分片序号）")
    @GetMapping("/multipart/{uploadId}/progress")
    public Result<Map<String, Object>> progress(@PathVariable String uploadId) {
        Long uploaderId = UserContextHolder.getUserId();
        List<Integer> uploadedChunks = assetUploadService.listUploadedChunks(uploadId, uploaderId);
        return Result.success(Map.of("upload_id", uploadId, "uploaded_chunks", uploadedChunks));
    }

    @Operation(summary = "合并分片并执行服务端权威完整性校验入库")
    @PostMapping("/multipart/{uploadId}/complete")
    public Result<AssetUploadResp> completeMultipart(@PathVariable String uploadId) {
        Long uploaderId = UserContextHolder.getUserId();
        return Result.success(assetUploadService.completeMultipartUpload(uploadId, uploaderId));
    }

    @Operation(summary = "取消未完成分片上传并释放暂存分片")
    @DeleteMapping("/multipart/{uploadId}")
    public Result<Void> abortMultipart(@PathVariable String uploadId) {
        Long uploaderId = UserContextHolder.getUserId();
        assetUploadService.abortMultipartUpload(uploadId, uploaderId);
        return Result.success();
    }

    @Operation(summary = "删除素材并按引用计数释放底层存储")
    @DeleteMapping("/asset/{assetId}")
    public Result<Void> deleteAsset(@PathVariable Long assetId) {
        Long uploaderId = UserContextHolder.getUserId();
        assetUploadService.deleteAsset(assetId, uploaderId);
        return Result.success();
    }
}
