package com.lqzc.controller;

import com.lqzc.common.Result;
import com.lqzc.common.domain.ShareLink;
import com.lqzc.common.req.ShareCreateReq;
import com.lqzc.common.resp.ShareCreateResp;
import com.lqzc.common.resp.ShareResolveResp;
import com.lqzc.service.ShareLinkService;
import com.lqzc.service.impl.ShareLinkServiceImpl;
import com.lqzc.utils.UserContextHolder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Tag(name = "C端-商品与优惠券分享短链")
@RestController
@RequestMapping("/mall/share")
@RequiredArgsConstructor
public class MallShareController {

    private final ShareLinkService shareLinkService;

    @Operation(summary = "创建分享短链", description = "支持创建瓷砖商品(1)或优惠券(2)分享短链")
    @PostMapping("/create")
    public Result<ShareCreateResp> create(@RequestBody ShareCreateReq req) {
        Long customerId = UserContextHolder.getCustomerId();
        return Result.success(
                shareLinkService.createShareLink(req, ShareLinkServiceImpl.CREATOR_CUSTOMER, customerId)
        );
    }

    @Operation(summary = "解析分享短链", description = "公开接口：经布隆过滤器与多级缓存校验后返回商品或优惠券详情")
    @GetMapping("/resolve/{shortCode}")
    public Result<ShareResolveResp> resolve(
            @Parameter(description = "短链码") @PathVariable String shortCode,
            @Parameter(description = "可选访问口令") @RequestParam(required = false) String passcode) {
        return Result.success(shareLinkService.resolveShareLink(shortCode, passcode));
    }

    @Operation(summary = "通过优惠券分享短链一键领券")
    @PostMapping("/claim/{shortCode}")
    public Result<Map<String, String>> claimByShare(
            @Parameter(description = "短链码") @PathVariable String shortCode,
            @Parameter(description = "可选访问口令") @RequestParam(required = false) String passcode) {
        Long customerId = UserContextHolder.getCustomerId();
        Map<String, String> data = shareLinkService.claimCouponByShare(shortCode, passcode, customerId);
        return new Result<>(200, "领取申请已受理，正在发券", data);
    }

    @Operation(summary = "查询我创建的分享短链")
    @GetMapping("/my")
    public Result<List<ShareLink>> myShares() {
        Long customerId = UserContextHolder.getCustomerId();
        return Result.success(shareLinkService.listCreatorLinks(ShareLinkServiceImpl.CREATOR_CUSTOMER, customerId));
    }

    @Operation(summary = "主动取消分享短链", description = "触发缓存淘汰、负缓存标记与黑名单布隆写入")
    @DeleteMapping("/{shortCode}")
    public Result<Void> revoke(@PathVariable String shortCode) {
        Long customerId = UserContextHolder.getCustomerId();
        shareLinkService.revokeShareLink(shortCode, ShareLinkServiceImpl.CREATOR_CUSTOMER, customerId);
        return Result.success();
    }
}
