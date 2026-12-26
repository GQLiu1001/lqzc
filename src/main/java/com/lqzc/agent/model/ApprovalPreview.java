package com.lqzc.agent.model;

import java.util.Map;

/**
 * 写操作挂起前生成的结构化确认卡片内容（由具体 Tool 实现类在真正落库前计算）。
 * <p>
 * 例如入库操作会提前查出当前库存并计算“120 → 170 (+50)”，让店员一目了然再点确认。
 */
public record ApprovalPreview(
        String title,
        String summary,
        String riskLevel,
        Map<String, Object> details
) {
}
