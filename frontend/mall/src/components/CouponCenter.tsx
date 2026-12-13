import { useState, useEffect, useRef } from "react";
import { Dialog, DialogContent, DialogHeader, DialogTitle, DialogDescription } from "@/components/ui/dialog";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { useToast } from "@/hooks/use-toast";
import { Ticket, Gift, Clock, Check, Loader2 } from "lucide-react";
import { couponApi, CouponMarket, isLoggedIn } from "@/lib/api";

interface CouponCenterProps {
  isOpen: boolean;
  onClose: () => void;
  onLoginRequired?: () => void;
}

export function CouponCenter({ isOpen, onClose, onLoginRequired }: CouponCenterProps) {
  const [coupons, setCoupons] = useState<CouponMarket[]>([]);
  const [loading, setLoading] = useState(false);
  const [receiving, setReceiving] = useState<number | null>(null);
  const [pendingCoupons, setPendingCoupons] = useState<Record<number, boolean>>({});
  const pollingIds = useRef(new Set<string>());
  const { toast } = useToast();
  const pendingKey = (templateId: number) => `coupon:pending:${templateId}`;

  // 获取领券中心列表
  const fetchCoupons = async () => {
    try {
      setLoading(true);
      const data = await couponApi.getMarket();
      setCoupons(data);
      for (const coupon of data) {
        const messageId = localStorage.getItem(pendingKey(coupon.id));
        if (messageId && coupon.is_received) {
          localStorage.removeItem(pendingKey(coupon.id));
        } else if (messageId) {
          setPendingCoupons(prev => ({ ...prev, [coupon.id]: true }));
          void pollReceiveStatus(coupon, messageId);
        }
      }
    } catch (error) {
      console.error("获取优惠券列表失败:", error);
    } finally {
      setLoading(false);
    }
  };

  // 领取优惠券
  const pollReceiveStatus = async (coupon: CouponMarket, messageId: string) => {
    if (pollingIds.current.has(messageId)) return;
    pollingIds.current.add(messageId);
    try {
      for (let attempt = 0; attempt < 40; attempt++) {
        await new Promise(resolve => setTimeout(resolve, 1500));
        try {
          const status = await couponApi.getReceiveStatus(messageId);
          if (status === "SUCCEEDED") {
            localStorage.removeItem(pendingKey(coupon.id));
            toast({ title: "领取成功！", description: `${coupon.title} 已放入您的优惠券包` });
            setCoupons(prev => prev.map(c => c.id === coupon.id ? { ...c, is_received: true } : c));
            setPendingCoupons(prev => ({ ...prev, [coupon.id]: false }));
            return;
          }
          if (status === "REVIEW" || status === "CANCELLING" || status === "CANCELLED" || status === "REJECTED") {
            localStorage.removeItem(pendingKey(coupon.id));
            toast({
              title: status === "REVIEW" || status === "CANCELLING" ? "发券处理中断" : "领取未完成",
              description: status === "REVIEW" || status === "CANCELLING" ? "工作人员正在排查，请稍后查看或联系客服" : "本次领取未成功，请稍后查看",
              variant: "destructive",
            });
            setPendingCoupons(prev => ({ ...prev, [coupon.id]: false }));
            return;
          }
        } catch (error) {
          console.warn("暂时无法查询发券状态", error);
        }
      }
      toast({ title: "仍在发券中", description: "无需重复领取；再次打开领券中心会继续查询状态" });
    } finally {
      pollingIds.current.delete(messageId);
    }
  };

  const receiveCoupon = async (coupon: CouponMarket) => {
    if (!isLoggedIn()) {
      toast({
        title: "请先登录",
        description: "登录后即可领取优惠券",
        variant: "destructive",
      });
      onClose();
      onLoginRequired?.();
      return;
    }

    if (coupon.is_received) {
      toast({
        title: "已领取",
        description: "您已经领取过该优惠券",
      });
      return;
    }

    try {
      setReceiving(coupon.id);
      const accepted = await couponApi.receive(coupon.id);
      localStorage.setItem(pendingKey(coupon.id), accepted.message_id);
      setPendingCoupons(prev => ({ ...prev, [coupon.id]: true }));
      toast({
        title: "领取申请已受理",
        description: "正在发券，到账后会提示您",
      });
      void pollReceiveStatus(coupon, accepted.message_id);
    } catch (error) {
      toast({
        title: "领取失败",
        description: error instanceof Error ? error.message : "请稍后重试",
        variant: "destructive",
      });
    } finally {
      setReceiving(null);
    }
  };

  useEffect(() => {
    if (isOpen) {
      fetchCoupons();
    }
  }, [isOpen]);

  // 获取优惠券类型文字
  const getCouponTypeText = (type: number) => {
    switch (type) {
      case 1: return "满减券";
      case 2: return "折扣券";
      case 3: return "现金券";
      default: return "优惠券";
    }
  };

  // 获取优惠内容描述
  const getCouponDesc = (coupon: CouponMarket) => {
    if (coupon.type === 1 && coupon.threshold_amount && coupon.discount_amount) {
      return `满${coupon.threshold_amount}元减${coupon.discount_amount}元`;
    }
    if (coupon.type === 2 && coupon.discount_rate) {
      return `${(coupon.discount_rate * 10).toFixed(1)}折优惠`;
    }
    if (coupon.type === 3 && coupon.discount_amount) {
      return `立减${coupon.discount_amount}元`;
    }
    return coupon.title;
  };

  const shortDate = (val?: string) => (val ? String(val).slice(0, 10) : "-");

  return (
    <Dialog open={isOpen} onOpenChange={onClose}>
      <DialogContent className="sm:max-w-[540px] max-h-[82vh] bg-[#faf9f7] border-stone-200 p-0 overflow-hidden">
        <div className="px-6 pt-5 pb-4 bg-white border-b border-stone-100">
          <DialogHeader>
            <DialogTitle className="flex items-center gap-2 text-lg font-bold text-slate-900">
              <span className="w-8 h-8 rounded-lg bg-amber-100 text-amber-600 flex items-center justify-center">
                <Gift className="h-4 w-4" />
              </span>
              领券中心
            </DialogTitle>
            <DialogDescription className="text-xs text-slate-500">
              大促限时限量发放，领取后下单自动抵扣最优优惠
            </DialogDescription>
          </DialogHeader>
        </div>

        <div className="p-5 space-y-3 max-h-[60vh] overflow-y-auto">
          {loading ? (
            <div className="flex justify-center items-center py-12">
              <Loader2 className="h-5 w-5 animate-spin text-amber-600" />
              <span className="ml-2 text-sm text-slate-500">加载优惠券...</span>
            </div>
          ) : coupons.length === 0 ? (
            <div className="text-center py-12 text-slate-400">
              <Ticket className="h-10 w-10 mx-auto mb-2 text-stone-300" />
              <p className="text-sm">暂无可领取的优惠券</p>
            </div>
          ) : (
            coupons.map((coupon) => (
              <div
                key={coupon.id}
                className={`relative rounded-xl border overflow-hidden transition-all ${
                  coupon.is_received
                    ? "border-stone-200 bg-stone-50"
                    : "border-amber-200/80 bg-white hover:shadow-md hover:border-amber-300"
                }`}
              >
                <div className="flex items-stretch">
                  {/* 左侧面额 */}
                  <div
                    className={`w-28 shrink-0 flex flex-col items-center justify-center p-3 ${
                      coupon.is_received
                        ? "bg-stone-200/70 text-stone-500"
                        : "bg-gradient-to-br from-amber-500 to-orange-500 text-white"
                    }`}
                  >
                    <div className="flex items-baseline leading-none">
                      {coupon.type === 2 ? (
                        <>
                          <span className="text-3xl font-bold tabular-nums">
                            {((coupon.discount_rate || 0) * 10).toFixed(1).replace(/\.0$/, "")}
                          </span>
                          <span className="text-xs ml-0.5 font-medium">折</span>
                        </>
                      ) : (
                        <>
                          <span className="text-xs mr-0.5 font-medium">¥</span>
                          <span className="text-3xl font-bold tabular-nums">
                            {coupon.discount_amount || 0}
                          </span>
                        </>
                      )}
                    </div>
                    <Badge
                      variant="secondary"
                      className={`mt-2 text-[10px] border-0 px-2 py-0 ${
                        coupon.is_received
                          ? "bg-stone-300/70 text-stone-600"
                          : "bg-white/20 text-white"
                      }`}
                    >
                      {getCouponTypeText(coupon.type)}
                    </Badge>
                  </div>

                  {/* 中间描述 */}
                  <div className="flex-1 min-w-0 p-3.5 flex flex-col justify-center">
                    <h4
                      className={`font-semibold text-sm truncate ${
                        coupon.is_received ? "text-stone-400" : "text-slate-900"
                      }`}
                    >
                      {coupon.title}
                    </h4>
                    <p
                      className={`text-xs mt-1 ${
                        coupon.is_received ? "text-stone-400" : "text-slate-600"
                      }`}
                    >
                      {getCouponDesc(coupon)}
                    </p>
                    <div className="flex items-center gap-1 mt-1.5 text-[11px] text-slate-400 tabular-nums">
                      <Clock className="h-3 w-3 shrink-0" />
                      <span>
                        {shortDate(coupon.valid_from)} ~ {shortDate(coupon.valid_to)}
                      </span>
                    </div>
                  </div>

                  {/* 右侧按钮 */}
                  <div className="flex items-center pr-3.5 pl-2">
                    <Button
                      size="sm"
                      disabled={coupon.is_received || receiving === coupon.id || pendingCoupons[coupon.id]}
                      onClick={() => receiveCoupon(coupon)}
                      className={`h-8 rounded-full px-3.5 text-xs font-medium ${
                        coupon.is_received
                          ? "bg-stone-200 text-stone-500 cursor-not-allowed"
                          : "bg-slate-900 hover:bg-slate-800 text-white"
                      }`}
                    >
                      {receiving === coupon.id ? (
                        <Loader2 className="h-3.5 w-3.5 animate-spin" />
                      ) : pendingCoupons[coupon.id] ? (
                        "发券中"
                      ) : coupon.is_received ? (
                        <>
                          <Check className="h-3.5 w-3.5 mr-1" />
                          已领取
                        </>
                      ) : (
                        "立即抢领"
                      )}
                    </Button>
                  </div>
                </div>
              </div>
            ))
          )}
        </div>
      </DialogContent>
    </Dialog>
  );
}
