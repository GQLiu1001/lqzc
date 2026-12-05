package com.lqzc.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.lqzc.common.domain.ShareLink;
import com.lqzc.common.enums.ShareBizType;
import com.lqzc.common.req.ShareCreateReq;
import com.lqzc.common.resp.ShareCreateResp;
import com.lqzc.common.resp.ShareResolveResp;

import java.util.List;
import java.util.Map;

/**
 * 商品与优惠券分享短链服务
 */
public interface ShareLinkService extends IService<ShareLink> {

    /** 创建分享短链（creatorType: 1=C端客户, 2=后台管理员） */
    ShareCreateResp createShareLink(ShareCreateReq req, int creatorType, Long creatorId);

    /** 解析并校验分享短链（白名单布隆拦截 -> 空值/失效缓存 -> 正向详情缓存 -> 互斥锁单飞回源） */
    ShareResolveResp resolveShareLink(String shortCode, String passcode);

    /** 通过优惠券分享短链一键领券 */
    Map<String, String> claimCouponByShare(String shortCode, String passcode, Long customerId);

    /** 主动撤销分享短链（支持创建者本人或后台管理员撤销，触发缓存淘汰与黑名单标记） */
    void revokeShareLink(String shortCode, int operatorType, Long operatorId);

    /** 目标对象下架/删除时联动失效关联短链 */
    int invalidateByTarget(ShareBizType bizType, Long targetId);

    /** 查询指定创建者的分享短链列表 */
    List<ShareLink> listCreatorLinks(int creatorType, Long creatorId);
}
