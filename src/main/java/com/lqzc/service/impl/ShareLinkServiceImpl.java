package com.lqzc.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lqzc.cache.bloom.BloomClient;
import com.lqzc.common.constant.RedisConstant;
import com.lqzc.common.domain.CouponTemplate;
import com.lqzc.common.domain.CustomerCoupon;
import com.lqzc.common.domain.InventoryItem;
import com.lqzc.common.domain.ShareLink;
import com.lqzc.common.enums.ShareBizType;
import com.lqzc.common.exception.LianqingException;
import com.lqzc.common.message.CouponReceiveMessage;
import com.lqzc.common.req.ShareCreateReq;
import com.lqzc.common.resp.ShareCreateResp;
import com.lqzc.common.resp.ShareResolveResp;
import com.lqzc.mapper.ShareLinkMapper;
import com.lqzc.service.*;
import com.lqzc.utils.ShortCodeGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Service
@RequiredArgsConstructor
public class ShareLinkServiceImpl extends ServiceImpl<ShareLinkMapper, ShareLink>
        implements ShareLinkService {

    public static final int CREATOR_CUSTOMER = 1;
    public static final int CREATOR_ADMIN = 2;

    private static final int DEFAULT_EXPIRE_HOURS = 168; // 默认 7 天
    private static final int MAX_EXPIRE_HOURS = 24 * 365;
    private static final int MAX_CODE_ATTEMPTS = 5;

    /** 正向缓存基础 TTL：30 分钟 + 0~5 分钟随机抖动，防止缓存雪崩 */
    private static final long BASE_DETAIL_TTL_MS = TimeUnit.MINUTES.toMillis(30);
    private static final long DETAIL_JITTER_MAX_MS = TimeUnit.MINUTES.toMillis(5);
    /** 布隆误判空值缓存 TTL：2 分钟 */
    private static final long NOT_FOUND_NULL_TTL_MINUTES = 2L;
    /** 主动失效/过期负缓存 TTL：30 分钟 */
    private static final long REVOKED_NULL_TTL_MINUTES = 30L;

    private static final String NULL_MARKER_NOT_FOUND = "NOT_FOUND";
    private static final String NULL_MARKER_REVOKED = "REVOKED";

    private final ShareLinkMapper shareLinkMapper;
    private final InventoryItemService inventoryItemService;
    private final CouponTemplateService couponTemplateService;
    private final CustomerCouponService customerCouponService;
    private final CouponClaimService couponClaimService;
    private final CouponClaimRepository couponClaimRepository;
    private final StockAvailabilityRepository stockAvailabilityRepository;
    private final BloomClient bloomClient;
    private final StringRedisTemplate stringRedisTemplate;
    private final RedissonClient redissonClient;
    private final ObjectMapper objectMapper;

    private final AtomicBoolean bloomWarmedUp = new AtomicBoolean(false);

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ShareCreateResp createShareLink(ShareCreateReq req, int creatorType, Long creatorId) {
        if (req == null) {
            throw new LianqingException("创建分享参数不能为空");
        }
        ShareBizType bizType = ShareBizType.fromCode(req.getBizType());
        if (bizType == null) {
            throw new LianqingException("不支持的分享业务类型");
        }
        if (req.getTargetId() == null || req.getTargetId() <= 0) {
            throw new LianqingException("分享目标ID非法");
        }
        if (req.getMaxClicks() != null && req.getMaxClicks() <= 0) {
            throw new LianqingException("最大访问次数必须大于0");
        }
        String passcode = normalizePasscode(req.getPasscode());

        int expireHours = (req.getExpireHours() == null || req.getExpireHours() <= 0)
                ? DEFAULT_EXPIRE_HOURS
                : Math.min(req.getExpireHours(), MAX_EXPIRE_HOURS);
        Date now = new Date();
        Date requestedExpireTime = new Date(now.getTime() + TimeUnit.HOURS.toMillis(expireHours));

        String snapshotTitle;
        Date finalExpireTime = requestedExpireTime;

        if (bizType == ShareBizType.ITEM) {
            InventoryItem item = inventoryItemService.getById(req.getTargetId());
            if (item == null) {
                throw new LianqingException("分享的商品不存在");
            }
            snapshotTitle = buildItemTitle(item);
        } else {
            CouponTemplate template = couponTemplateService.getById(req.getTargetId());
            if (template == null) {
                throw new LianqingException("分享的优惠券不存在");
            }
            if (template.getStatus() == null || template.getStatus() != 1) {
                throw new LianqingException("该优惠券已下架，无法创建分享");
            }
            if (template.getValidTo() != null && !template.getValidTo().after(now)) {
                throw new LianqingException("该优惠券活动已结束，无法创建分享");
            }
            // 短链有效期与优惠券活动结束时间对齐，防止短链生命周期超出券模板有效期
            if (template.getValidTo() != null && template.getValidTo().before(finalExpireTime)) {
                finalExpireTime = template.getValidTo();
            }
            snapshotTitle = template.getTitle();
        }

        ensureBloomWarmedUp();
        String shortCode = generateUniqueShortCode();

        ShareLink link = new ShareLink();
        link.setShortCode(shortCode);
        link.setBizType(bizType.getCode());
        link.setTargetId(req.getTargetId());
        link.setCreatorType(creatorType);
        link.setCreatorId(creatorId);
        link.setStatus(1);
        link.setPasscode(passcode);
        link.setExpireTime(finalExpireTime);
        link.setMaxClicks(req.getMaxClicks());
        link.setClickCount(0L);
        link.setSnapshotTitle(snapshotTitle);
        link.setCreateTime(now);
        link.setUpdateTime(now);

        if (shareLinkMapper.insert(link) <= 0) {
            throw new LianqingException("创建分享短链失败");
        }

        bloomClient.add(RedisConstant.SHARE_SHORT_CODE_BLOOM, shortCode);
        stringRedisTemplate.delete(nullCacheKey(shortCode));
        cacheShareLink(link);

        return ShareCreateResp.builder()
                .shortCode(shortCode)
                .shortUrl("/s/" + shortCode)
                .bizType(link.getBizType())
                .targetId(link.getTargetId())
                .snapshotTitle(snapshotTitle)
                .passcode(passcode)
                .maxClicks(link.getMaxClicks())
                .expireTime(finalExpireTime)
                .build();
    }

    @Override
    public ShareResolveResp resolveShareLink(String shortCode, String passcode) {
        // 0. 格式前置快速过滤：非法字符或长度直接拒绝，零 Redis/DB 开销
        if (!ShortCodeGenerator.isValidShortCode(shortCode)) {
            throw new LianqingException("分享链接不存在或已失效");
        }

        ensureBloomWarmedUp();

        // 1. 白名单布隆过滤器 O(1) 拦截：布隆判定不存在则 100% 不存在，彻底阻断随机短链穿透 DB
        if (!bloomClient.fastContains(RedisConstant.SHARE_SHORT_CODE_BLOOM, shortCode)) {
            throw new LianqingException("分享链接不存在或已失效");
        }

        // 2. 空值/失效防穿透缓存检查（承接 0.1% 布隆误判流量与主动撤销/过期后的流量）
        String nullMarker = stringRedisTemplate.opsForValue().get(nullCacheKey(shortCode));
        if (nullMarker != null) {
            if (NULL_MARKER_REVOKED.equals(nullMarker)) {
                throw new LianqingException("分享链接已失效或已过期");
            }
            throw new LianqingException("分享链接不存在或已失效");
        }

        // 3. 查询正向缓存；未命中时通过分布式锁 Single-Flight 回源数据库
        ShareLink link = getOrLoadShareLink(shortCode);

        // 4. 校验有效期与访问口令（口令错误不消耗访问次数）
        Date now = new Date();
        if (link.getExpireTime() != null && !link.getExpireTime().after(now)) {
            markLinkInvalidatedInCache(shortCode, true);
            throw new LianqingException("分享链接已过期");
        }
        if (StringUtils.hasText(link.getPasscode()) && !link.getPasscode().equals(passcode)) {
            throw new LianqingException("分享访问口令错误");
        }

        // 5. 校验并组装目标商品/优惠券实时数据；若目标已下架/删除则联动失效短链
        ShareBizType bizType = ShareBizType.fromCode(link.getBizType());
        ShareResolveResp.SharedItemInfo itemInfo = null;
        ShareResolveResp.SharedCouponInfo couponInfo = null;
        String redirectPath;

        if (bizType == ShareBizType.ITEM) {
            InventoryItem item = inventoryItemService.getById(link.getTargetId());
            if (item == null) {
                disableAndInvalidate(link);
                throw new LianqingException("分享的商品已下架或不存在");
            }
            int available = resolveAvailableStock(item);
            itemInfo = ShareResolveResp.SharedItemInfo.builder()
                    .id(item.getId())
                    .model(item.getModel())
                    .manufacturer(item.getManufacturer())
                    .specification(item.getSpecification())
                    .surface(item.getSurface())
                    .category(item.getCategory())
                    .sellingPrice(item.getSellingPrice())
                    .unitPerBox(item.getUnitPerBox())
                    .availableAmount(available)
                    .picture(item.getPicture())
                    .remark(item.getRemark())
                    .build();
            redirectPath = "/mall/items?itemId=" + item.getId();
        } else if (bizType == ShareBizType.COUPON) {
            CouponTemplate template = couponTemplateService.getById(link.getTargetId());
            if (template == null || template.getStatus() == null || template.getStatus() != 1
                    || (template.getValidTo() != null && !template.getValidTo().after(now))) {
                disableAndInvalidate(link);
                throw new LianqingException("分享的优惠券已下架或活动已结束");
            }
            couponInfo = ShareResolveResp.SharedCouponInfo.builder()
                    .id(template.getId())
                    .title(template.getTitle())
                    .type(template.getType())
                    .thresholdAmount(template.getThresholdAmount())
                    .discountAmount(template.getDiscountAmount())
                    .discountRate(template.getDiscountRate())
                    .maxDiscount(template.getMaxDiscount())
                    .validFrom(template.getValidFrom())
                    .validTo(template.getValidTo())
                    .build();
            redirectPath = "/mall/coupon?templateId=" + template.getId();
        } else {
            throw new LianqingException("分享链接类型异常");
        }

        // 6. 原子累加有效点击次数并校验 maxClicks 阈值
        int updated = shareLinkMapper.incrementClickIfAllowed(shortCode);
        if (updated <= 0) {
            markLinkInvalidatedInCache(shortCode, true);
            throw new LianqingException("分享链接访问次数已达上限或已失效");
        }
        long currentClicks = (link.getClickCount() == null ? 0L : link.getClickCount()) + 1L;
        if (link.getMaxClicks() != null && currentClicks >= link.getMaxClicks()) {
            // 达到最大次数阈值后立即失效缓存，后续请求无需再打到数据库
            markLinkInvalidatedInCache(shortCode, true);
        }

        return ShareResolveResp.builder()
                .shortCode(shortCode)
                .bizType(link.getBizType())
                .targetId(link.getTargetId())
                .snapshotTitle(link.getSnapshotTitle())
                .redirectPath(redirectPath)
                .clickCount(currentClicks)
                .expireTime(link.getExpireTime())
                .itemInfo(itemInfo)
                .couponInfo(couponInfo)
                .build();
    }

    @Override
    public Map<String, String> claimCouponByShare(String shortCode, String passcode, Long customerId) {
        if (customerId == null) {
            throw new LianqingException("请先登录后再领取优惠券");
        }
        ShareResolveResp resolved = resolveShareLink(shortCode, passcode);
        if (!Objects.equals(resolved.getBizType(), ShareBizType.COUPON.getCode())) {
            throw new LianqingException("该分享短链不是优惠券分享链接");
        }
        CouponTemplate template = couponTemplateService.getById(resolved.getTargetId());
        if (template == null || template.getStatus() == null || template.getStatus() != 1) {
            throw new LianqingException("优惠券不存在或已下架");
        }
        Date now = new Date();
        if (template.getValidFrom() != null && now.before(template.getValidFrom())) {
            throw new LianqingException("优惠券活动尚未开始");
        }
        if (template.getValidTo() != null && now.after(template.getValidTo())) {
            throw new LianqingException("优惠券活动已结束");
        }

        ensureCouponStockInitialized(template);
        CouponReceiveMessage message = couponClaimService.accept(
                customerId,
                template.getId(),
                template.getTitle(),
                template.getValidTo(),
                template.getPerUserLimit() == null ? 1 : template.getPerUserLimit()
        );
        return Map.of(
                "short_code", shortCode,
                "template_id", String.valueOf(template.getId()),
                "message_id", message.getMessageId(),
                "status", "PROCESSING"
        );
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void revokeShareLink(String shortCode, int operatorType, Long operatorId) {
        if (!ShortCodeGenerator.isValidShortCode(shortCode)) {
            throw new LianqingException("短链码格式非法");
        }
        ShareLink link = shareLinkMapper.selectOne(
                new LambdaQueryWrapper<ShareLink>().eq(ShareLink::getShortCode, shortCode)
        );
        if (link == null) {
            throw new LianqingException("分享短链不存在");
        }
        if (operatorType != CREATOR_ADMIN) {
            if (!Objects.equals(link.getCreatorType(), operatorType)
                    || !Objects.equals(link.getCreatorId(), operatorId)) {
                throw new LianqingException("无权撤销他人的分享短链");
            }
        }
        disableAndInvalidate(link);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int invalidateByTarget(ShareBizType bizType, Long targetId) {
        if (bizType == null || targetId == null) {
            return 0;
        }
        List<ShareLink> activeLinks = shareLinkMapper.selectList(
                new LambdaQueryWrapper<ShareLink>()
                        .eq(ShareLink::getBizType, bizType.getCode())
                        .eq(ShareLink::getTargetId, targetId)
                        .eq(ShareLink::getStatus, 1)
        );
        if (activeLinks.isEmpty()) {
            return 0;
        }
        shareLinkMapper.update(null, new LambdaUpdateWrapper<ShareLink>()
                .eq(ShareLink::getBizType, bizType.getCode())
                .eq(ShareLink::getTargetId, targetId)
                .eq(ShareLink::getStatus, 1)
                .set(ShareLink::getStatus, 0)
                .set(ShareLink::getUpdateTime, new Date()));

        for (ShareLink link : activeLinks) {
            markLinkInvalidatedInCache(link.getShortCode(), true);
        }
        log.info("目标对象状态变更触发关联短链批量失效: bizType={}, targetId={}, count={}",
                bizType, targetId, activeLinks.size());
        return activeLinks.size();
    }

    @Override
    public List<ShareLink> listCreatorLinks(int creatorType, Long creatorId) {
        return shareLinkMapper.selectList(
                new LambdaQueryWrapper<ShareLink>()
                        .eq(ShareLink::getCreatorType, creatorType)
                        .eq(creatorId != null, ShareLink::getCreatorId, creatorId)
                        .orderByDesc(ShareLink::getCreateTime)
        );
    }

    // ==================== 内部缓存与一致性控制 ====================

    private ShareLink getOrLoadShareLink(String shortCode) {
        ShareLink cached = readCachedShareLink(shortCode);
        if (cached != null) {
            return cached;
        }

        RLock lock = redissonClient.getLock(RedisConstant.SHARE_RESOLVE_LOCK_PREFIX + shortCode);
        boolean locked = false;
        try {
            locked = lock.tryLock(300, 5000, TimeUnit.MILLISECONDS);
            if (!locked) {
                // 短暂等待后重读缓存，避免热点短链瞬时击穿
                Thread.sleep(50L);
                ShareLink retryCached = readCachedShareLink(shortCode);
                if (retryCached != null) {
                    return retryCached;
                }
                throw new LianqingException("当前访问人数过多，请稍后重试");
            }

            // Double-check 负缓存与正向缓存
            String nullMarker = stringRedisTemplate.opsForValue().get(nullCacheKey(shortCode));
            if (nullMarker != null) {
                if (NULL_MARKER_REVOKED.equals(nullMarker)) {
                    throw new LianqingException("分享链接已失效或已过期");
                }
                throw new LianqingException("分享链接不存在或已失效");
            }
            ShareLink doubleChecked = readCachedShareLink(shortCode);
            if (doubleChecked != null) {
                return doubleChecked;
            }

            // 唯一一次数据库回源查询
            ShareLink dbLink = shareLinkMapper.selectOne(
                    new LambdaQueryWrapper<ShareLink>().eq(ShareLink::getShortCode, shortCode)
            );
            if (dbLink == null) {
                // 白名单布隆过滤器发生极低概率误判：写入短期 NOT_FOUND 负缓存，阻断后续重复回源
                stringRedisTemplate.opsForValue().set(
                        nullCacheKey(shortCode), NULL_MARKER_NOT_FOUND, NOT_FOUND_NULL_TTL_MINUTES, TimeUnit.MINUTES);
                throw new LianqingException("分享链接不存在或已失效");
            }

            Date now = new Date();
            boolean expired = dbLink.getExpireTime() != null && !dbLink.getExpireTime().after(now);
            boolean clicksExhausted = dbLink.getMaxClicks() != null
                    && dbLink.getClickCount() != null
                    && dbLink.getClickCount() >= dbLink.getMaxClicks();
            if (dbLink.getStatus() == null || dbLink.getStatus() != 1 || expired || clicksExhausted) {
                markLinkInvalidatedInCache(shortCode, true);
                throw new LianqingException("分享链接已失效或已过期");
            }

            cacheShareLink(dbLink);
            return dbLink;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LianqingException("解析分享短链被中断，请稍后重试");
        } finally {
            if (locked && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    private void cacheShareLink(ShareLink link) {
        long ttlMs = computeAlignedCacheTtlMillis(link.getExpireTime());
        if (ttlMs <= 0) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(link);
            stringRedisTemplate.opsForValue().set(detailCacheKey(link.getShortCode()), json, ttlMs, TimeUnit.MILLISECONDS);
        } catch (JsonProcessingException e) {
            log.warn("序列化短链缓存失败: shortCode={}", link.getShortCode(), e);
        }
    }

    private ShareLink readCachedShareLink(String shortCode) {
        String json = stringRedisTemplate.opsForValue().get(detailCacheKey(shortCode));
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, ShareLink.class);
        } catch (JsonProcessingException e) {
            log.warn("反序列化短链缓存失败，自动淘汰脏缓存: shortCode={}", shortCode, e);
            stringRedisTemplate.delete(detailCacheKey(shortCode));
            return null;
        }
    }

    /**
     * 计算与业务过期时间对齐且带随机抖动的缓存 TTL，既避免缓存晚于业务过期失效，又防止批量短链同时过期造成缓存雪崩。
     */
    static long computeAlignedCacheTtlMillis(Date expireTime) {
        long jitteredTtl = BASE_DETAIL_TTL_MS + ThreadLocalRandom.current().nextLong(DETAIL_JITTER_MAX_MS + 1);
        if (expireTime == null) {
            return jitteredTtl;
        }
        long remaining = expireTime.getTime() - System.currentTimeMillis();
        if (remaining <= 0) {
            return 0L;
        }
        return Math.min(jitteredTtl, remaining);
    }

    private void disableAndInvalidate(ShareLink link) {
        if (link.getId() != null && Objects.equals(link.getStatus(), 1)) {
            ShareLink update = new ShareLink();
            update.setId(link.getId());
            update.setStatus(0);
            update.setUpdateTime(new Date());
            shareLinkMapper.updateById(update);
        }
        markLinkInvalidatedInCache(link.getShortCode(), true);
    }

    private void markLinkInvalidatedInCache(String shortCode, boolean addToBlacklistBloom) {
        stringRedisTemplate.delete(detailCacheKey(shortCode));
        long jitterMinutes = REVOKED_NULL_TTL_MINUTES + ThreadLocalRandom.current().nextLong(5);
        stringRedisTemplate.opsForValue().set(
                nullCacheKey(shortCode), NULL_MARKER_REVOKED, jitterMinutes, TimeUnit.MINUTES);
        if (addToBlacklistBloom) {
            bloomClient.add(RedisConstant.SHARE_SHORT_CODE_BLACKLIST_BLOOM, shortCode);
        }
    }

    private void ensureBloomWarmedUp() {
        if (bloomWarmedUp.get()) {
            return;
        }
        synchronized (this) {
            if (bloomWarmedUp.get()) {
                return;
            }
            Date now = new Date();
            List<ShareLink> activeLinks = shareLinkMapper.selectList(
                    new LambdaQueryWrapper<ShareLink>()
                            .select(ShareLink::getShortCode, ShareLink::getExpireTime)
                            .eq(ShareLink::getStatus, 1)
            );
            for (ShareLink link : activeLinks) {
                if (link.getShortCode() != null
                        && (link.getExpireTime() == null || link.getExpireTime().after(now))) {
                    bloomClient.add(RedisConstant.SHARE_SHORT_CODE_BLOOM, link.getShortCode());
                }
            }
            bloomWarmedUp.set(true);
        }
    }

    private String generateUniqueShortCode() {
        for (int i = 0; i < MAX_CODE_ATTEMPTS; i++) {
            String candidate = ShortCodeGenerator.generateShortCode();
            boolean exists = bloomClient.mightContain(
                    RedisConstant.SHARE_SHORT_CODE_BLOOM,
                    candidate,
                    code -> shareLinkMapper.selectCount(
                            new LambdaQueryWrapper<ShareLink>().eq(ShareLink::getShortCode, code)) > 0
            );
            if (!exists) {
                return candidate;
            }
        }
        throw new LianqingException("系统繁忙，生成分享短链失败，请稍后再试");
    }

    private int resolveAvailableStock(InventoryItem item) {
        try {
            return stockAvailabilityRepository.available(item.getId(), false);
        } catch (RuntimeException e) {
            return Math.max(0, item.getTotalAmount() == null ? 0 : item.getTotalAmount());
        }
    }

    private void ensureCouponStockInitialized(CouponTemplate template) {
        Long templateId = template.getId();
        String stockKey = CouponClaimService.stockKey(templateId);
        if (stringRedisTemplate.opsForValue().get(stockKey) != null) {
            return;
        }
        String lockKey = "coupon:{" + templateId + "}:init:lock";
        String lockToken = UUID.randomUUID().toString();
        Boolean locked = stringRedisTemplate.opsForValue().setIfAbsent(lockKey, lockToken, 10, TimeUnit.SECONDS);
        if (Boolean.TRUE.equals(locked)) {
            try {
                if (stringRedisTemplate.opsForValue().get(stockKey) != null) {
                    return;
                }
                long receivedCount = customerCouponService.count(
                        new LambdaQueryWrapper<CustomerCoupon>().eq(CustomerCoupon::getTemplateId, templateId)
                );
                long outstanding = couponClaimRepository.outstandingCount(templateId);
                long remainStock = Math.max(0,
                        (template.getTotalIssued() == null ? 0 : template.getTotalIssued()) - receivedCount - outstanding);
                stringRedisTemplate.opsForValue().set(stockKey, String.valueOf(remainStock));
            } finally {
                stringRedisTemplate.execute(new DefaultRedisScript<>(
                                "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
                                Long.class),
                        Collections.singletonList(lockKey), lockToken);
            }
        } else {
            for (int attempt = 0; attempt < 60; attempt++) {
                if (Boolean.TRUE.equals(stringRedisTemplate.hasKey(stockKey))) {
                    return;
                }
                try {
                    Thread.sleep(30L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new LianqingException("优惠券库存初始化被中断，请稍后重试");
                }
            }
            throw new LianqingException("优惠券库存初始化中，请稍后重试");
        }
    }

    private static String normalizePasscode(String passcode) {
        if (!StringUtils.hasText(passcode)) {
            return null;
        }
        String trimmed = passcode.trim();
        if (!trimmed.matches("^[0-9A-Za-z]{4,16}$")) {
            throw new LianqingException("访问口令需为 4~16 位字母或数字");
        }
        return trimmed;
    }

    private static String buildItemTitle(InventoryItem item) {
        StringBuilder sb = new StringBuilder();
        if (StringUtils.hasText(item.getManufacturer())) {
            sb.append(item.getManufacturer()).append(' ');
        }
        sb.append(item.getModel());
        if (StringUtils.hasText(item.getSpecification())) {
            sb.append(" (").append(item.getSpecification()).append(')');
        }
        return sb.toString();
    }

    private static String detailCacheKey(String shortCode) {
        return RedisConstant.SHARE_DETAIL_CACHE_PREFIX + shortCode;
    }

    private static String nullCacheKey(String shortCode) {
        return RedisConstant.SHARE_NULL_CACHE_PREFIX + shortCode;
    }
}
