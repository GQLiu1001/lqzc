package com.lqzc.pay;

import com.lqzc.common.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 本地仿真支付宝收银台 API（含故障注入开关：正常回调 / 重复回调 / 回调丢失 / 签名篡改）。
 */
@Tag(name = "仿真支付宝收银台")
@RestController
@RequestMapping("/mock-pay")
@RequiredArgsConstructor
@Slf4j
public class MockAlipayController {

    private final MockAlipayGateway mockAlipayGateway;
    private final MallPaymentService mallPaymentService;

    @Operation(summary = "获取仿真交易详情")
    @GetMapping("/trade/{outTradeNo}")
    public Result<Map<String, Object>> tradeInfo(@PathVariable String outTradeNo) {
        MockAlipayGateway.MockTrade trade = mockAlipayGateway.getTrade(outTradeNo);
        if (trade == null) {
            return Result.fail(404, "未找到仿真交易记录: " + outTradeNo, null);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("outTradeNo", trade.getOutTradeNo());
        data.put("tradeNo", trade.getTradeNo());
        data.put("totalAmount", trade.getTotalAmount());
        data.put("subject", trade.getSubject());
        data.put("status", trade.getStatus().name());
        data.put("lastSimulateMode", trade.getLastSimulateMode());
        return Result.success(data);
    }

    @Operation(summary = "触发仿真支付与回调故障注入")
    @PostMapping("/simulate")
    public Result<Map<String, Object>> simulate(@RequestBody Map<String, String> req) {
        String outTradeNo = req.get("outTradeNo");
        String mode = req.getOrDefault("mode", "NORMAL");

        Map<String, Object> trace = new LinkedHashMap<>();
        trace.put("outTradeNo", outTradeNo);
        trace.put("mode", mode);

        switch (mode) {
            case "NORMAL" -> {
                Map<String, String> notifyParams = mockAlipayGateway.markPaidAndBuildNotifyParams(outTradeNo, mode);
                MallPaymentService.NotifyOutcome outcome = mallPaymentService.handleAlipayNotify(notifyParams);
                trace.put("callbackCount", 1);
                trace.put("accepted", outcome.accepted());
                trace.put("idempotentHit", outcome.idempotentHit());
                trace.put("detail", outcome.message());
            }
            case "DUPLICATE_CALLBACK" -> {
                Map<String, String> notifyParams = mockAlipayGateway.markPaidAndBuildNotifyParams(outTradeNo, mode);
                List<Map<String, Object>> attempts = new ArrayList<>();
                for (int i = 1; i <= 3; i++) {
                    MallPaymentService.NotifyOutcome outcome = mallPaymentService.handleAlipayNotify(notifyParams);
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("attempt", i);
                    item.put("accepted", outcome.accepted());
                    item.put("idempotentHit", outcome.idempotentHit());
                    item.put("message", outcome.message());
                    attempts.add(item);
                }
                trace.put("callbackCount", 3);
                trace.put("attempts", attempts);
                trace.put("detail", "已连续发送 3 次相同 RSA2 签名回调：第 1 次扣库存落库，后 2 次均命中幂等拦截");
            }
            case "DROPPED_CALLBACK" -> {
                mockAlipayGateway.markPaidAndBuildNotifyParams(outTradeNo, mode);
                trace.put("callbackCount", 0);
                trace.put("detail", "网关已标记支付成功，但故意丢弃异步回调！请回到商城触发查询状态（GET /mall/pay/status），验证主动查单自动补单。");
            }
            case "TAMPERED_SIGN" -> {
                Map<String, String> tampered = mockAlipayGateway.buildTamperedNotifyParams(outTradeNo);
                MallPaymentService.NotifyOutcome outcome = mallPaymentService.handleAlipayNotify(tampered);
                trace.put("callbackCount", 1);
                trace.put("accepted", outcome.accepted());
                trace.put("detail", "已篡改回调金额为 ¥0.01 并投递，服务端验签结果：" + outcome.message());
            }
            default -> {
                return Result.fail(400, "不支持的仿真模式: " + mode, null);
            }
        }
        return Result.success(trace);
    }
}
