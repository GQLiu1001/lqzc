package com.lqzc.controller;

import com.lqzc.common.Result;
import com.lqzc.common.domain.ShareLink;
import com.lqzc.common.req.ShareCreateReq;
import com.lqzc.common.resp.ShareCreateResp;
import com.lqzc.service.ShareLinkService;
import com.lqzc.service.impl.ShareLinkServiceImpl;
import com.lqzc.utils.UserContextHolder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "后台-分享短链管理")
@RestController
@RequestMapping("/admin/share")
@RequiredArgsConstructor
public class AdminShareController {

    private final ShareLinkService shareLinkService;

    @Operation(summary = "后台生成推广分享短链")
    @PostMapping("/create")
    public Result<ShareCreateResp> create(@RequestBody ShareCreateReq req) {
        Long adminUserId = UserContextHolder.getUserId();
        return Result.success(
                shareLinkService.createShareLink(req, ShareLinkServiceImpl.CREATOR_ADMIN, adminUserId)
        );
    }

    @Operation(summary = "查询后台创建的推广短链")
    @GetMapping("/list")
    public Result<List<ShareLink>> list() {
        return Result.success(shareLinkService.listCreatorLinks(ShareLinkServiceImpl.CREATOR_ADMIN, null));
    }

    @Operation(summary = "后台强制下架/失效指定短链")
    @DeleteMapping("/{shortCode}")
    public Result<Void> revoke(@PathVariable String shortCode) {
        Long adminUserId = UserContextHolder.getUserId();
        shareLinkService.revokeShareLink(shortCode, ShareLinkServiceImpl.CREATOR_ADMIN, adminUserId);
        return Result.success();
    }
}
