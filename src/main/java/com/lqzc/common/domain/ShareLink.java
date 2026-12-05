package com.lqzc.common.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 商品与优惠券分享短链表
 *
 * @TableName share_link
 */
@TableName(value = "share_link")
@Data
public class ShareLink {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** Base62 分享短链码 */
    private String shortCode;

    /** 业务类型：1=商品(ITEM) 2=优惠券(COUPON) */
    private Integer bizType;

    /** 目标对象ID（inventory_item.id 或 coupon_template.id） */
    private Long targetId;

    /** 创建人类型：1=C端客户 2=后台管理员 */
    private Integer creatorType;

    /** 创建人ID */
    private Long creatorId;

    /** 状态：1=有效 0=已撤销/失效 */
    private Integer status;

    /** 可选访问口令 */
    private String passcode;

    /** 过期时间（NULL 表示不过期） */
    private Date expireTime;

    /** 最大有效访问次数（NULL 表示不限） */
    private Integer maxClicks;

    /** 累计有效访问次数 */
    private Long clickCount;

    /** 分享标题快照 */
    private String snapshotTitle;

    private Date createTime;

    private Date updateTime;
}
