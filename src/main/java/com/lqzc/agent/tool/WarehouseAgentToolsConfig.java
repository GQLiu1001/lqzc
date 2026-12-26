package com.lqzc.agent.tool;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.lqzc.agent.model.AgentContext;
import com.lqzc.agent.model.AgentRole;
import com.lqzc.agent.model.ApprovalPreview;
import com.lqzc.agent.model.ToolAccessMode;
import com.lqzc.common.constant.LogConstant;
import com.lqzc.common.domain.InventoryItem;
import com.lqzc.common.domain.InventoryLog;
import com.lqzc.common.req.LogsInboundReq;
import com.lqzc.common.req.OrderNewReq;
import com.lqzc.mcp.tool.WarehouseMcpTools;
import com.lqzc.service.InventoryItemService;
import com.lqzc.service.InventoryLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.lqzc.agent.tool.MallAgentToolsConfig.optInt;
import static com.lqzc.agent.tool.MallAgentToolsConfig.optText;
import static com.lqzc.agent.tool.MallAgentToolsConfig.prop;
import static com.lqzc.agent.tool.MallAgentToolsConfig.reqText;
import static com.lqzc.agent.tool.MallAgentToolsConfig.schema;

/**
 * 门店与仓储管理专属工具（仅 {@link AgentRole#ADMIN_OPERATOR} 可见）。
 * <p>
 * 支持店员/仓管直接通过自然语言完成：
 * <ul>
 *   <li>查仓库库存与近期出入库流水（只读，走 FlexPool 并行）；</li>
 *   <li>自然语言入库（{@code inbound_inventory}）— 先核对当前库存并预览“入库前 → 入库后”变化卡片，确认后事务落库；</li>
 *   <li>自然语言出库（{@code outbound_inventory}）— 先校验库存充足并预览扣减卡片，确认后事务落库；</li>
 *   <li>自然语言流水冲正（{@code reverse_inventory_log}）— 预览待冲正流水并确认后执行日志与库存冲正。</li>
 * </ul>
 */
@Configuration
@RequiredArgsConstructor
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(prefix = "lqzc.agent", name = "enabled", havingValue = "true", matchIfMissing = true)
public class WarehouseAgentToolsConfig {

    private final WarehouseMcpTools warehouseMcpTools;
    private final InventoryItemService inventoryItemService;
    private final InventoryLogService inventoryLogService;
    private final TransactionTemplate transactionTemplate;

    @Bean
    public AgentTool getWarehouseInventoryTool() {
        return new AgentTool() {
            @Override
            public String name() {
                return "get_warehouse_inventory";
            }

            @Override
            public String description() {
                return "查询指定仓库中某型号或商品 ID 的实时库存快照、仓位与单价";
            }

            @Override
            public Map<String, Object> parametersSchema() {
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("warehouse_num", prop("integer", "仓库编号，例如 1 或 2"));
                props.put("model", prop("string", "商品型号，与 item_id 二选一"));
                props.put("item_id", prop("integer", "库存项 ID，与 model 二选一"));
                return schema(props, List.of("warehouse_num"));
            }

            @Override
            public Set<AgentRole> allowedRoles() {
                return EnumSet.of(AgentRole.ADMIN_OPERATOR);
            }

            @Override
            public ToolAccessMode accessMode() {
                return ToolAccessMode.READ_ONLY;
            }

            @Override
            public Object execute(JsonNode args, AgentContext ctx) {
                int warehouseNum = optInt(args, "warehouse_num", 1);
                Long itemId = args.hasNonNull("item_id") ? args.get("item_id").asLong() : null;
                String model = optText(args, "model");
                return warehouseMcpTools.getWarehouseInventory(warehouseNum, itemId, model);
            }
        };
    }

    @Bean
    public AgentTool getInventoryLogsTool() {
        return new AgentTool() {
            @Override
            public String name() {
                return "get_inventory_logs";
            }

            @Override
            public String description() {
                return "查询某商品近 N 天的出入库与调拨流水明细（支持按 model 或 item_id 查询）";
            }

            @Override
            public Map<String, Object> parametersSchema() {
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("model", prop("string", "商品型号，例如 A8001（与 item_id 二选一）"));
                props.put("item_id", prop("integer", "商品 ID（与 model 二选一）"));
                props.put("days", prop("integer", "查询最近多少天，默认 7"));
                props.put("limit", prop("integer", "返回条数，默认 10"));
                return schema(props, List.of());
            }

            @Override
            public Set<AgentRole> allowedRoles() {
                return EnumSet.of(AgentRole.ADMIN_OPERATOR);
            }

            @Override
            public ToolAccessMode accessMode() {
                return ToolAccessMode.READ_ONLY;
            }

            @Override
            public Object execute(JsonNode args, AgentContext ctx) {
                InventoryItem item = resolveItem(args);
                int days = optInt(args, "days", 7);
                int limit = optInt(args, "limit", 10);
                int wh = item.getWarehouseNum() == null ? 1 : item.getWarehouseNum();
                return warehouseMcpTools.getInventoryLog(wh, item.getId(), days, limit);
            }
        };
    }

    @Bean
    public AgentTool inboundInventoryTool() {
        return new AgentTool() {
            @Override
            public String name() {
                return "inbound_inventory";
            }

            @Override
            public String description() {
                return "店员自然语言办理商品入库（例如“把 A8001 入库 50 箱，备注佛山新到货”）。会先弹出入库确认卡片，确认后正式加库存并记入库流水";
            }

            @Override
            public Map<String, Object> parametersSchema() {
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("model", prop("string", "瓷砖型号，例如 A8001"));
                props.put("quantity", prop("integer", "入库数量（正整数）"));
                props.put("warehouse_num", prop("integer", "目标仓库编号，可选，默认使用该商品原仓库"));
                props.put("remark", prop("string", "入库备注，可选"));
                return schema(props, List.of("model", "quantity"));
            }

            @Override
            public Set<AgentRole> allowedRoles() {
                return EnumSet.of(AgentRole.ADMIN_OPERATOR);
            }

            @Override
            public ToolAccessMode accessMode() {
                return ToolAccessMode.WRITE_APPROVAL;
            }

            @Override
            public ApprovalPreview preview(JsonNode args, AgentContext ctx) {
                InventoryItem item = resolveItemByModel(reqText(args, "model"));
                int qty = requirePositiveInt(args, "quantity");
                int targetWh = args.hasNonNull("warehouse_num") ? args.get("warehouse_num").asInt() :
                        (item.getWarehouseNum() == null ? 1 : item.getWarehouseNum());
                int before = item.getTotalAmount() == null ? 0 : item.getTotalAmount();
                int after = before + qty;
                String remark = optText(args, "remark");

                Map<String, Object> details = new LinkedHashMap<>();
                details.put("商品型号", item.getModel());
                details.put("规格", item.getSpecification() == null ? "-" : item.getSpecification());
                details.put("入库仓库", targetWh + " 号仓");
                details.put("库存变化", before + " → " + after + " (+" + qty + ")");
                details.put("备注", (remark == null || remark.isBlank()) ? "AI 助手自然语言入库" : remark);

                return new ApprovalPreview(
                        "确认商品入库：" + item.getModel() + " +" + qty,
                        item.getModel() + " 将入库 " + qty + " 件至 " + targetWh + " 号仓（库存 " + before + " → " + after + "）",
                        "MEDIUM",
                        details
                );
            }

            @Override
            public Object execute(JsonNode args, AgentContext ctx) {
                InventoryItem item = resolveItemByModel(reqText(args, "model"));
                int qty = requirePositiveInt(args, "quantity");
                int targetWh = args.hasNonNull("warehouse_num") ? args.get("warehouse_num").asInt() :
                        (item.getWarehouseNum() == null ? 1 : item.getWarehouseNum());
                String remark = optText(args, "remark");

                return transactionTemplate.execute(status -> {
                    LogsInboundReq req = new LogsInboundReq();
                    BeanUtils.copyProperties(item, req);
                    req.setWarehouseNum(targetWh);
                    req.setTotalAmount(qty);
                    req.setRemark((remark == null || remark.isBlank()) ? "AI 助手入库" : remark);
                    if (req.getCategory() != null && req.getCategory() >= 3) {
                        req.setUnitPerBox(1);
                    }
                    Long itemId = inventoryItemService.postInboundItem(req);
                    inventoryLogService.postInboundLog(req, itemId);
                    InventoryItem refreshed = inventoryItemService.getById(itemId);
                    return Map.of(
                            "item_id", itemId,
                            "model", item.getModel(),
                            "warehouse_num", targetWh,
                            "added_quantity", qty,
                            "current_stock", refreshed == null ? (item.getTotalAmount() + qty) : refreshed.getTotalAmount()
                    );
                });
            }
        };
    }

    @Bean
    public AgentTool outboundInventoryTool() {
        return new AgentTool() {
            @Override
            public String name() {
                return "outbound_inventory";
            }

            @Override
            public String description() {
                return "店员自然语言办理商品出库（例如“B6002 出库 20 箱，备注门店自提”）。会先弹出出库确认卡片，确认后扣减库存并记录负数出库流水";
            }

            @Override
            public Map<String, Object> parametersSchema() {
                Map<String, Object> props = new LinkedHashMap<>();
                props.put("model", prop("string", "瓷砖型号，例如 B6002"));
                props.put("quantity", prop("integer", "出库数量（正整数）"));
                props.put("remark", prop("string", "出库原因或备注，可选"));
                return schema(props, List.of("model", "quantity"));
            }

            @Override
            public Set<AgentRole> allowedRoles() {
                return EnumSet.of(AgentRole.ADMIN_OPERATOR);
            }

            @Override
            public ToolAccessMode accessMode() {
                return ToolAccessMode.WRITE_APPROVAL;
            }

            @Override
            public ApprovalPreview preview(JsonNode args, AgentContext ctx) {
                InventoryItem item = resolveItemByModel(reqText(args, "model"));
                int qty = requirePositiveInt(args, "quantity");
                int before = item.getTotalAmount() == null ? 0 : item.getTotalAmount();
                if (before < qty) {
                    throw new IllegalStateException("库存不足：" + item.getModel() + " 当前仅剩 " + before + "，无法出库 " + qty);
                }
                int after = before - qty;
                String remark = optText(args, "remark");

                Map<String, Object> details = new LinkedHashMap<>();
                details.put("商品型号", item.getModel());
                details.put("所在仓库", (item.getWarehouseNum() == null ? 1 : item.getWarehouseNum()) + " 号仓");
                details.put("库存变化", before + " → " + after + " (-" + qty + ")");
                details.put("备注", (remark == null || remark.isBlank()) ? "AI 助手自然语言出库" : remark);

                return new ApprovalPreview(
                        "确认商品出库：" + item.getModel() + " -" + qty,
                        item.getModel() + " 将出库 " + qty + " 件（库存 " + before + " → " + after + "）",
                        "HIGH",
                        details
                );
            }

            @Override
            public Object execute(JsonNode args, AgentContext ctx) {
                InventoryItem item = resolveItemByModel(reqText(args, "model"));
                int qty = requirePositiveInt(args, "quantity");
                String remark = optText(args, "remark");

                return transactionTemplate.execute(status -> {
                    OrderNewReq.OrderNewItem outItem = new OrderNewReq.OrderNewItem();
                    outItem.setItemId(item.getId());
                    outItem.setAmount(qty);
                    List<OrderNewReq.OrderNewItem> items = List.of(outItem);

                    inventoryItemService.postOutboundItem(items);
                    String label = (remark == null || remark.isBlank()) ? "AI 助手出库" : remark;
                    inventoryLogService.postOutboundLog(items, label);
                    InventoryItem refreshed = inventoryItemService.getById(item.getId());
                    return Map.of(
                            "item_id", item.getId(),
                            "model", item.getModel(),
                            "outbound_quantity", qty,
                            "current_stock", refreshed == null ? (item.getTotalAmount() - qty) : refreshed.getTotalAmount()
                    );
                });
            }
        };
    }

    @Bean
    public AgentTool reverseInventoryLogTool() {
        return new AgentTool() {
            @Override
            public String name() {
                return "reverse_inventory_log";
            }

            @Override
            public String description() {
                return "针对误录的出入库流水发起冲正（撤销原库存变动并生成冲正流水），会先展示流水详情卡片待确认";
            }

            @Override
            public Map<String, Object> parametersSchema() {
                return schema(
                        Map.of("log_id", prop("integer", "需要冲正的库存流水 ID")),
                        List.of("log_id")
                );
            }

            @Override
            public Set<AgentRole> allowedRoles() {
                return EnumSet.of(AgentRole.ADMIN_OPERATOR);
            }

            @Override
            public ToolAccessMode accessMode() {
                return ToolAccessMode.WRITE_APPROVAL;
            }

            @Override
            public ApprovalPreview preview(JsonNode args, AgentContext ctx) {
                long logId = args.path("log_id").asLong(-1);
                if (logId <= 0) {
                    throw new IllegalArgumentException("请提供有效的流水 ID（log_id）");
                }
                InventoryLog logRecord = inventoryLogService.getById(logId);
                if (logRecord == null) {
                    throw new IllegalStateException("未找到库存流水 #" + logId);
                }
                if (Integer.valueOf(LogConstant.REVERSAL).equals(logRecord.getLogType())) {
                    throw new IllegalStateException("流水 #" + logId + " 已经是冲正状态，不可重复冲正");
                }
                InventoryItem item = inventoryItemService.getById(logRecord.getItemId());
                Map<String, Object> details = new LinkedHashMap<>();
                details.put("流水编号", "#" + logRecord.getId());
                details.put("关联型号", item == null ? ("#" + logRecord.getItemId()) : item.getModel());
                details.put("原变动数量", logRecord.getAmountChange());
                details.put("原备注", logRecord.getRemark() == null ? "-" : logRecord.getRemark());
                return new ApprovalPreview(
                        "确认冲正库存流水 #" + logId,
                        "将撤销流水 #" + logId + " 的库存变动（原变动 " + logRecord.getAmountChange() + "）并写入冲正记录",
                        "HIGH",
                        details
                );
            }

            @Override
            public Object execute(JsonNode args, AgentContext ctx) {
                long logId = args.path("log_id").asLong(-1);
                return transactionTemplate.execute(status -> {
                    InventoryLog original = inventoryLogService.getById(logId);
                    if (original == null) {
                        throw new IllegalStateException("未找到库存流水 #" + logId);
                    }
                    int originalType = original.getLogType();
                    if (originalType == LogConstant.REVERSAL) {
                        throw new IllegalStateException("流水 #" + logId + " 已被冲正，不可重复操作");
                    }
                    original.setLogType(LogConstant.REVERSAL);
                    inventoryLogService.updateById(original);
                    inventoryLogService.logReversal(original);

                    original.setLogType(originalType);
                    inventoryItemService.itemReversal(original);

                    InventoryItem refreshed = inventoryItemService.getById(original.getItemId());
                    return Map.of(
                            "reversed_log_id", logId,
                            "item_id", original.getItemId(),
                            "current_stock", refreshed == null ? 0 : refreshed.getTotalAmount()
                    );
                });
            }
        };
    }

    private InventoryItem resolveItem(JsonNode args) {
        if (args != null && args.hasNonNull("item_id")) {
            InventoryItem byId = inventoryItemService.getById(args.get("item_id").asLong());
            if (byId != null) {
                return byId;
            }
        }
        String model = optText(args, "model");
        if (model != null && !model.isBlank()) {
            return resolveItemByModel(model);
        }
        throw new IllegalArgumentException("请提供商品型号（model）或商品 ID（item_id）");
    }

    private InventoryItem resolveItemByModel(String model) {
        InventoryItem item = inventoryItemService.getOne(new LambdaQueryWrapper<InventoryItem>()
                .eq(InventoryItem::getModel, model)
                .last("LIMIT 1"));
        if (item == null) {
            throw new IllegalStateException("未找到商品型号: " + model);
        }
        return item;
    }

    private int requirePositiveInt(JsonNode args, String field) {
        if (args == null || !args.hasNonNull(field)) {
            throw new IllegalArgumentException("缺少必填参数: " + field);
        }
        int v = args.get(field).asInt(0);
        if (v <= 0) {
            throw new IllegalArgumentException(field + " 必须为正整数");
        }
        return v;
    }
}
