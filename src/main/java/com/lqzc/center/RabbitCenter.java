package com.lqzc.center;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.lqzc.common.domain.Driver;
import com.lqzc.common.domain.DriverIncomeLog;
import com.lqzc.common.domain.OrderInfo;
import com.lqzc.common.exception.LianqingException;
import com.lqzc.common.message.DriverIncomeMessage;
import com.lqzc.config.RabbitMQConfig;
import com.lqzc.mapper.OrderInfoMapper;
import com.lqzc.mapper.DriverMapper;
import com.lqzc.mapper.DriverIncomeLogMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Date;

@Service
@Slf4j
@RequiredArgsConstructor
public class RabbitCenter {
    private final OrderInfoMapper orderInfoMapper;
    private final DriverMapper driverMapper;
    private final DriverIncomeLogMapper driverIncomeLogMapper;

    @Transactional(rollbackFor = Exception.class)
    @RabbitListener(queues = RabbitMQConfig.ADD_MONEY_QUEUE)
    public void addDriverMoney(DriverIncomeMessage message) {
        validateMessage(message);
        String orderNo = message.getOrderNo();

        Long processedCount = driverIncomeLogMapper.selectCount(
                new LambdaQueryWrapper<DriverIncomeLog>()
                        .eq(DriverIncomeLog::getOrderNo, orderNo)
                        .or()
                        .eq(DriverIncomeLog::getMessageId, message.getMessageId())
        );
        if (processedCount != null && processedCount > 0) {
            log.info("司机收益消息已处理，跳过重复消费: messageId={}", message.getMessageId());
            return;
        }

        OrderInfo order = orderInfoMapper.selectByOrderNo(orderNo);
        if (order == null) {
            throw new LianqingException("找不到订单: " + orderNo);
        }
        log.debug("开始处理司机收益消息: messageId={}, orderNo={}", message.getMessageId(), orderNo);

        Long driverId = order.getDriverId();
        if (driverId == null || order.getDeliveryFee() == null) {
            throw new LianqingException("订单缺少司机或配送费信息: " + orderNo);
        }

        Driver driverInfo = driverMapper.selectById(driverId);
        if (driverInfo == null) {
            log.error("找不到司机信息，无法处理司机收益: driverId={}", driverId);
            throw new LianqingException("找不到司机信息: Driver ID " + driverId);
        }

        DriverIncomeLog incomeLog = new DriverIncomeLog();
        incomeLog.setOrderNo(orderNo);
        incomeLog.setDriverId(driverId);
        incomeLog.setAmount(order.getDeliveryFee());
        incomeLog.setMessageId(message.getMessageId());
        incomeLog.setCreateTime(new Date());

        try {
            driverIncomeLogMapper.insert(incomeLog);
        } catch (DuplicateKeyException e) {
            log.info("司机收益消息并发重复消费，按幂等成功处理: messageId={}", message.getMessageId());
            return;
        }

        int rowsAffected = driverMapper.incrementMoney(driverId, order.getDeliveryFee());
        if (rowsAffected != 1) {
            // 如果更新失败，抛出异常以触发事务回滚
            throw new LianqingException("更新司机余额失败，受影响行数不为1。司机ID: " + driverId);
        }
        log.info("司机收益结算成功: messageId={}, driverId={}, orderNo={}, amount={}",
                message.getMessageId(), driverId, orderNo, order.getDeliveryFee());
    }

    private void validateMessage(DriverIncomeMessage message) {
        if (message == null
                || message.getMessageId() == null || message.getMessageId().isBlank()
                || message.getOrderNo() == null || message.getOrderNo().isBlank()) {
            throw new IllegalArgumentException("司机收益消息缺少必要业务字段");
        }
    }
}
