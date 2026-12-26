package com.lqzc.agent.tool;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.lqzc.agent.model.AgentContext;
import com.lqzc.agent.model.AgentRole;
import com.lqzc.agent.model.ApprovalPreview;
import com.lqzc.agent.model.ToolAccessMode;
import com.lqzc.common.domain.OrderInfo;
import com.lqzc.mcp.tool.MallMcpTools;
import com.lqzc.pay.MallPaymentService;
import com.lqzc.service.OrderInfoService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 商城商品查询 + C 端客户专属工具注册配置。
 * <p>
 * 权限硬隔离要点：
 * <ul>
 *   <li>商品/热销查询对 {@link AgentRole#MALL_CUSTOMER} 与 {@link AgentRole#ADMIN_OPERATOR} 均开放；</li>
 *   <li>客户订单、支付同步与申请退款仅对 {@link AgentRole#MALL_CUSTOMER} 开放，且强制从
 *       {@link AgentContext#actorId()} 读取 customerId，彻底规避 Prompt 注入越权查询/退款他人订单。</li>
 * </ul>
 */
@Configuration
@RequiredArgsConstructor
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "lqzc.agent", name = "enabled", havingValue = "true", matchIfMissing = true)
public class MallAgentToolsConfig {

    private final MallMcpTools mallMcpTools;
    private final MallPaymentService mallPaymentService;
    private final OrderInfoService orderInfoService;

    @Bean
    public AgentTool lookupInventoryTool() {
        return new AgentTool() {
            @Override
            public String name() {
                return "lookup_inventory";
            }

            @Override
            public String description() {
                return "根据瓷砖型号精确查询商品库存、规格、单价、所在仓库与分类信息（例如 A8001、B6002）";
            }

            @Override
            public Map<String, Object> parametersSchema() {
                return schema(
                        Map.of("model", prop("string", "瓷砖商品型号，例如 A8001")),
                        List.of("model")
                );
            }

            @Override
            public Set<AgentRole> allowedRoles() {
                return EnumSet.of(AgentRole.MALL_CUSTOMER, AgentRole.ADMIN_OPERATOR);
            }

            @Override
            public ToolAccessMode accessMode() {
                return ToolAccessMode.READ_ONLY;
            }

            @Override
            public Object execute(JsonNode args, AgentContext ctx) {
                return mallMcpTools.getInventoryByModel(reqText(args, "model"));
            }
        };
    }

    @Bean
    public AgentTool searchInventoryTool() {
        return new AgentTool() {
            @Override
            public String name() {
                return "search_inventory";
            }

            @Override
            public String description() {
                return "分页查询商城在售瓷砖商品，支持按品类（墙砖/地砖/胶/洁具）和表面工艺（抛光/哑光/釉面/通体大理石/微晶石/岩板）筛选";
            }

            @Override
            public Map<String, Object> parametersSchema() {
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("category", prop("string", "商品品类，可选：墙砖/地砖/胶/洁具"));
                props.put("surface", prop("string", "表面工艺，可选：抛光/哑光/釉面/通体大理石/微晶石/岩板"));
                props.put("current", prop("integer", "页码，默认 1"));
                props.put("size", prop("integer", "每页条数，默认 8"));
                return schema(props, List.of());
            }

            @Override
            public Set<AgentRole> allowedRoles() {
                return EnumSet.of(AgentRole.MALL_CUSTOMER, AgentRole.ADMIN_OPERATOR);
            }

            @Override
            public ToolAccessMode accessMode() {
                return ToolAccessMode.READ_ONLY;
            }

            @Override
            public Object execute(JsonNode args, AgentContext ctx) {
                Integer current = optInt(args, "current", 1);
                Integer size = optInt(args, "size", 8);
                return mallMcpTools.searchInventory(current, size, optText(args, "category"), optText(args, "surface"));
            }
        };
    }

    @Bean
    public AgentTool getTopSalesTool() {
        return new AgentTool() {
            @Override
            public String name() {
                return "get_top_sales";
            }

            @Override
            public String description() {
                return "查询商城热销榜前五瓷砖型号及销量";
            }

            @Override
            public Map<String, Object> parametersSchema() {
                return schema(Map.of(), List.of());
            }

            @Override
            public Set<AgentRole> allowedRoles() {
                return EnumSet.of(AgentRole.MALL_CUSTOMER, AgentRole.ADMIN_OPERATOR);
            }

            @Override
            public ToolAccessMode accessMode() {
                return ToolAccessMode.READ_ONLY;
            }

            @Override
            public Object execute(JsonNode args, AgentContext ctx) {
                return mallMcpTools.getTopSales();
            }
        };
    }

    @Bean
    public AgentTool getMyOrdersTool() {
        return new AgentTool() {
            @Override
            public String name() {
                return "get_my_orders";
            }

            @Override
            public String description() {
                return "查询当前登录客户本人的最近订单列表（后端自动注入客户身份，无需传 customerId）";
            }

            @Override
            public Map<String, Object> parametersSchema() {
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("limit", prop("integer", "返回条数，默认 5，最大 20"));
                props.put("status", prop("integer", "可选状态筛选：0=待支付,1=待发货,2=配送中,3=待确认,4=已完成,5=已取消"));
                return schema(props, List.of());
            }

            @Override
            public Set<AgentRole> allowedRoles() {
                return EnumSet.of(AgentRole.MALL_CUSTOMER);
            }

            @Override
            public ToolAccessMode accessMode() {
                return ToolAccessMode.READ_ONLY;
            }

            @Override
            public Object execute(JsonNode args, AgentContext ctx) {
                Integer limit = optInt(args, "limit", 5);
                Integer status = args.hasNonNull("status") ? args.get("status").asInt() : null;
                return mallMcpTools.getCustomerOrders(ctx.actorId(), limit, status);
            }
        };
    }

    @Bean
    public AgentTool getMyOrderDetailTool() {
        return new AgentTool() {
            @Override
            public String name() {
                return "get_my_order_detail";
            }

            @Override
            public String description() {
                return "查询当前登录客户本人指定订单号的订单详情、支付状态、商品明细与物流进度";
            }

            @Override
            public Map<String, Object> parametersSchema() {
                return schema(
                        Map.of("order_no", prop("string", "订单编号，例如 ORD202612130001")),
                        List.of("order_no")
                );
            }

            @Override
            public Set<AgentRole> allowedRoles() {
                return EnumSet.of(AgentRole.MALL_CUSTOMER);
            }

            @Override
            public ToolAccessMode accessMode() {
                return ToolAccessMode.READ_ONLY;
            }

            @Override
            public Object execute(JsonNode args, AgentContext ctx) {
                return mallMcpTools.getCustomerOrderDetail(ctx.actorId(), reqText(args, "order_no"));
            }
        };
    }

    @Bean
    public AgentTool syncMyPaymentStatusTool() {
        return new AgentTool() {
            @Override
            public String name() {
                return "sync_my_payment_status";
            }

            @Override
            public String description() {
                return "针对客户已付款但订单仍显示待支付的情况，主动向支付宝网关反查交易状态并自动补单";
            }

            @Override
            public Map<String, Object> parametersSchema() {
                return schema(
                        Map.of("order_no", prop("string", "需要同步支付状态的订单编号")),
                        List.of("order_no")
                );
            }

            @Override
            public Set<AgentRole> allowedRoles() {
                return EnumSet.of(AgentRole.MALL_CUSTOMER);
            }

            @Override
            public ToolAccessMode accessMode() {
                return ToolAccessMode.READ_ONLY;
            }

            @Override
            public Object execute(JsonNode args, AgentContext ctx) {
                return mallPaymentService.queryAndSyncStatus(ctx.actorId(), reqText(args, "order_no"));
            }
        };
    }

    @Bean
    public AgentTool applyOrderRefundTool() {
        return new AgentTool() {
            @Override
            public String name() {
                return "apply_order_refund";
            }

            @Override
            public String description() {
                return "为当前登录客户本人的已支付未完成订单申请退款（高危资金操作，会自动弹出确认卡片待客户确认后再执行）";
            }

            @Override
            public Map<String, Object> parametersSchema() {
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("order_no", prop("string", "需要退款的订单编号"));
                props.put("reason", prop("string", "退款原因，可选"));
                return schema(props, List.of("order_no"));
            }

            @Override
            public Set<AgentRole> allowedRoles() {
                return EnumSet.of(AgentRole.MALL_CUSTOMER);
            }

            @Override
            public ToolAccessMode accessMode() {
                return ToolAccessMode.WRITE_APPROVAL;
            }

            @Override
            public ApprovalPreview preview(JsonNode args, AgentContext ctx) {
                String orderNo = reqText(args, "order_no");
                String reason = optText(args, "reason");
                OrderInfo order = orderInfoService.getOne(new LambdaQueryWrapper<OrderInfo>()
                        .eq(OrderInfo::getOrderNo, orderNo)
                        .eq(OrderInfo::getCustomerId, ctx.actorId()));
                if (order == null) {
                    throw new IllegalStateException("未找到属于您的订单: " + orderNo);
                }
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("订单编号", order.getOrderNo());
                details.put("退款金额", "¥" + (order.getPayableAmount() == null ? "0.00" : order.getPayableAmount()));
                details.put("退款原因", (reason == null || reason.isBlank()) ? "客户通过智能客服申请退款" : reason);
                details.put("联动回补", "自动回补商品库存、已用优惠券与抵扣积分");
                return new ApprovalPreview(
                        "确认申请订单退款",
                        "订单 " + order.getOrderNo() + "（¥" + order.getPayableAmount() + "）将发起原路退款并回补库存",
                        "HIGH",
                        details
                );
            }

            @Override
            public Object execute(JsonNode args, AgentContext ctx) {
                String orderNo = reqText(args, "order_no");
                String reason = optText(args, "reason");
                return mallPaymentService.refundOrder(
                        ctx.actorId(),
                        orderNo,
                        (reason == null || reason.isBlank()) ? "客户通过智能客服申请退款" : reason
                );
            }
        };
    }

    static Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", "object");
        map.put("properties", properties);
        map.put("required", required);
        return map;
    }

    static Map<String, Object> prop(String type, String description) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", type);
        map.put("description", description);
        return map;
    }

    static String reqText(JsonNode args, String field) {
        String val = optText(args, field);
        if (val == null || val.isBlank()) {
            throw new IllegalArgumentException("缺少必填参数: " + field);
        }
        return val;
    }

    static String optText(JsonNode args, String field) {
        if (args == null || !args.hasNonNull(field)) {
            return null;
        }
        String text = args.get(field).asText();
        return text == null ? null : text.trim();
    }

    static Integer optInt(JsonNode args, String field, int defaultValue) {
        if (args == null || !args.hasNonNull(field)) {
            return defaultValue;
        }
        return args.get(field).asInt(defaultValue);
    }
}
