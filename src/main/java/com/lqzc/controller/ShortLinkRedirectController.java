package com.lqzc.controller;

import com.lqzc.common.Result;
import com.lqzc.common.resp.ShareResolveResp;
import com.lqzc.service.ShareLinkService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;

@Tag(name = "短链公开访问入口")
@RestController
@RequestMapping("/s")
@RequiredArgsConstructor
public class ShortLinkRedirectController {

    private final ShareLinkService shareLinkService;

    @Operation(summary = "短链访问入口", description = "redirect=true 时返回 302 跳转，默认返回解析详情供前端/小程序渲染落地页")
    @GetMapping("/{shortCode}")
    public ResponseEntity<?> access(
            @PathVariable String shortCode,
            @RequestParam(required = false) String passcode,
            @RequestParam(defaultValue = "false") boolean redirect) {
        ShareResolveResp resolved = shareLinkService.resolveShareLink(shortCode, passcode);
        if (redirect) {
            HttpHeaders headers = new HttpHeaders();
            headers.setLocation(URI.create(resolved.getRedirectPath()));
            return new ResponseEntity<>(headers, HttpStatus.FOUND);
        }
        return ResponseEntity.ok(Result.success(resolved));
    }
}
