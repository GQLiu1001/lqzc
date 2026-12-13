package com.lqzc.controller;

import com.lqzc.common.Result;
import com.lqzc.common.req.MallPayCreateReq;
import com.lqzc.common.resp.MallPayStatusResp;
import com.lqzc.pay.MallPaymentService;
import com.lqzc.pay.PaymentGateway;
import com.lqzc.utils.UserContextHolder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * C 端统一支付控制器：
 * - POST /mall/pay/create          创建支付单并返回仿真收银台地址
 * - POST /mall/pay/notify/alipay   接收支付宝 RSA2 签名异步回调（免用户态拦截，由 RSA2 验签鉴权）
 * - GET  /mall/pay/status/{orderNo} 查询支付状态（本地未付时主动向网关查单兜底）
 * - POST /mall/pay/refund/{orderNo} 已支付订单逆向退款（联动库存回补与退券）
 */
@Tag(name = "C端-支付")
@RestController
@RequestMapping("/mall/pay")
@RequiredArgsConstructor
@Slf4j
public class MallPayController {

    private final MallPaymentService mallPaymentService;

    @Operation(summary = "发起支付", description = "创建待支付流水单并返回收银台链接（支持 RSA2 回调与故障注入）")
    @PostMapping("/create")
    public Result<MallPaymentService.CreatePaymentResult> create(@RequestBody MallPayCreateReq req) {
        Long customerId = UserContextHolder.getCustomerId();
        return Result.success(mallPaymentService.createPayment(customerId, req.getOrderNo(), req.getChannel()));
    }

    @Operation(summary = "支付宝异步回调入口", description = "验签 -> 校验金额 -> 乐观锁幂等扣库存与更新支付单")
    @PostMapping("/notify/alipay")
    public String alipayNotify(@RequestParam Map<String, String> params) {
        MallPaymentService.NotifyOutcome outcome = mallPaymentService.handleAlipayNotify(params);
        return outcome.accepted() ? "success" : "failure";
    }

    @Operation(summary = "查询支付状态", description = "本地未支付时自动向网关发起主动查单兜底补单")
    @GetMapping("/status/{orderNo}")
    public Result<MallPayStatusResp> status(@PathVariable String orderNo) {
        Long customerId = UserContextHolder.getCustomerId();
        return Result.success(mallPaymentService.queryAndSyncStatus(customerId, orderNo));
    }

    @Operation(summary = "申请订单退款", description = "调用支付网关退款并联动回补实物库存、退还优惠券与积分")
    @PostMapping("/refund/{orderNo}")
    public Result<PaymentGateway.RefundTradeResult> refund(
            @PathVariable String orderNo,
            @RequestParam(required = false, defaultValue = "客户申请退款") String reason) {
        Long customerId = UserContextHolder.getCustomerId();
        return Result.success(mallPaymentService.refundOrder(customerId, orderNo, reason));
    }
}
