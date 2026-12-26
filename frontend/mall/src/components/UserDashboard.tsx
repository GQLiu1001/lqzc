import { useEffect, useRef, type RefObject, useState, type FormEvent } from "react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from "@/components/ui/card";
import { Progress } from "@/components/ui/progress";
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from "@/components/ui/table";
import {
  Avatar,
  AvatarFallback,
  AvatarImage,
} from "@/components/ui/avatar";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import {
  ArrowLeft,
  Crown,
  History,
  MapPin,
  Sparkles,
  Ticket,
  Truck,
  Edit,
  Gift,
  Plus,
  RefreshCw,
  LogOut,
  Package,
  ChevronRight,
} from "lucide-react";
import { Input } from "@/components/ui/input";
import { Switch } from "@/components/ui/switch";
import { ProfileEditDialog } from "./ProfileEditDialog";
import { authApi, addressApi, pointsApi, couponApi, orderApi, payApi, UserProfile, Address, PointsOverview, PointsLog, MyCoupon, OrderListItem, isLoggedIn, clearCustomerToken } from "@/lib/api";
import { useToast } from "@/hooks/use-toast";
import { CouponCenter } from "./CouponCenter";

type UserDashboardProps = {
  onBack?: () => void;
};

type AddressForm = {
  id?: number;
  label: string;
  name: string;
  phone: string;
  province: string;
  city: string;
  district: string;
  detail: string;
  isDefault: boolean;
};

// 积分来源类型映射
const getSourceTypeName = (sourceType: number): string => {
  const typeMap: { [key: number]: string } = {
    1: '下单赠送',
    2: '退款回退',
    3: '支付抵扣',
    4: '人工调整',
  };
  return typeMap[sourceType] || '其他';
};

const UserDashboard = ({ onBack }: UserDashboardProps) => {
  const ordersRef = useRef<HTMLDivElement | null>(null);
  const addressRef = useRef<HTMLDivElement | null>(null);

  const scrollTo = (ref: RefObject<HTMLDivElement>) => {
    const headerOffset = 96; // 顶部固定bar高度 + 间距
    const el = ref.current;
    if (el) {
      const rect = el.getBoundingClientRect();
      const target = rect.top + window.scrollY - headerOffset;
      window.scrollTo({ top: target, behavior: "smooth" });
    }
  };

  const [orderDialogOpen, setOrderDialogOpen] = useState(false);
  const [activeOrder, setActiveOrder] = useState<OrderListItem | null>(null);
  const [addressDialogOpen, setAddressDialogOpen] = useState(false);
  const [editingAddress, setEditingAddress] = useState<AddressForm | null>(null);
  const [editingIndex, setEditingIndex] = useState<number | null>(null);
  const [detailDialog, setDetailDialog] = useState<"points" | "coupon" | null>(null);
  const [couponFilter, setCouponFilter] = useState<"all" | "valid" | "invalid">("all");
  const [addressFormError, setAddressFormError] = useState<string | null>(null);
  const [isAuthed, setIsAuthed] = useState(() => isLoggedIn());
  const [authTab, setAuthTab] = useState<"login" | "register" | "reset">("login");
  const [authForm, setAuthForm] = useState({
    phone: "",
    password: "",
    confirm: "",
    nickname: "",
  });
  const [authLoading, setAuthLoading] = useState(false);
  const [authError, setAuthError] = useState<string | null>(null);
  const { toast } = useToast();
  
  // 地址相关状态
  const [addresses, setAddresses] = useState<AddressForm[]>([]);
  const [addressLoading, setAddressLoading] = useState(false);
  
  // 积分相关状态
  const [pointsOverview, setPointsOverview] = useState<PointsOverview>({
    balance: 0,
    frozen: 0,
    total_earned: 0,
    total_spent: 0,
  });
  const [pointsLogs, setPointsLogs] = useState<PointsLog[]>([]);
  const [pointsLoading, setPointsLoading] = useState(false);
  
  // 优惠券相关状态
  const [myCoupons, setMyCoupons] = useState<MyCoupon[]>([]);
  const [couponsLoading, setCouponsLoading] = useState(false);
  
  // 订单相关状态
  const [orders, setOrders] = useState<OrderListItem[]>([]);
  const [ordersLoading, setOrdersLoading] = useState(false);
  
  // 领券中心状态
  const [couponCenterOpen, setCouponCenterOpen] = useState(false);

  // 订单筛选与右侧资产 Tab
  const [orderStatusFilter, setOrderStatusFilter] = useState<number | "all">("all");
  const [assetTab, setAssetTab] = useState<"coupon" | "points">("coupon");

  const openAddAddress = () => {
    setEditingAddress({
      label: "家",
      name: "",
      phone: "",
      province: "",
      city: "",
      district: "",
      detail: "",
      isDefault: false,
    });
    setEditingIndex(null);
    setAddressFormError(null);
    setAddressDialogOpen(true);
  };

  const openEditAddress = (addr: AddressForm, idx: number) => {
    setEditingAddress({ 
      ...addr,
      province: addr.province || '',
      city: addr.city || '',
      district: addr.district || '',
    });
    setEditingIndex(idx);
    setAddressFormError(null);
    setAddressDialogOpen(true);
  };

  const handleAuthSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setAuthError(null);
    setAuthLoading(true);

    try {
      if (authTab === "login") {
        // 登录
        if (!authForm.phone || !authForm.password) {
          throw new Error("请输入手机号和密码");
        }
        await authApi.login({ phone: authForm.phone, password: authForm.password });
        toast({ title: "登录成功", description: "欢迎回来！" });
        setIsAuthed(true);
      } else if (authTab === "register") {
        // 注册
        if (!authForm.phone || !authForm.password) {
          throw new Error("请输入手机号和密码");
        }
        if (authForm.password !== authForm.confirm) {
          throw new Error("两次输入的密码不一致");
        }
        await authApi.register({
          phone: authForm.phone,
          password: authForm.password,
          nickname: authForm.nickname || undefined,
          register_channel: "H5",
        });
        toast({ title: "注册成功", description: "请使用新账号登录" });
        setAuthTab("login");
        setAuthForm(prev => ({ ...prev, password: "", confirm: "" }));
      } else if (authTab === "reset") {
        // 忘记密码
        if (!authForm.phone || !authForm.password) {
          throw new Error("请输入手机号和新密码");
        }
        await authApi.forgotPassword({
          phone: authForm.phone,
          sms_code: "123456", // 简化实现，不校验短信码
          new_password: authForm.password,
        });
        toast({ title: "密码重置成功", description: "请使用新密码登录" });
        setAuthTab("login");
        setAuthForm(prev => ({ ...prev, password: "" }));
      }
    } catch (error) {
      const message = error instanceof Error ? error.message : "操作失败";
      setAuthError(message);
      toast({ title: "操作失败", description: message, variant: "destructive" });
    } finally {
      setAuthLoading(false);
    }
  };

  const handleLogout = async () => {
    try {
      await authApi.logout();
      toast({ title: "已退出登录" });
    } catch (error) {
      console.error("登出失败:", error);
    }
    setIsAuthed(false);
    setAuthTab("login");
    setAuthForm({ phone: "", password: "", confirm: "", nickname: "" });
  };

  const saveAddress = async () => {
    if (!editingAddress) return;
    if (!editingAddress.name || !editingAddress.phone || !editingAddress.detail) {
      setAddressFormError("请填写收货人、手机号和详细地址");
      return;
    }

    try {
      // 解析地址（简单处理，假设detail格式为"省 市 区 详细地址"）
      const parts = editingAddress.detail.split(' ');
      const province = parts[0] || '';
      const city = parts[1] || '';
      const district = parts[2] || '';
      const detailAddr = parts.slice(3).join(' ') || editingAddress.detail;

      const addressData: Address = {
        receiver_name: editingAddress.name,
        receiver_phone: editingAddress.phone,
        province: province,
        city: city,
        district: district,
        detail: detailAddr,
        tag: editingAddress.label,
        is_default: editingAddress.isDefault ? 1 : 0,
      };

      if (editingAddress.id) {
        // 修改地址
        addressData.id = editingAddress.id;
        await addressApi.updateAddress(addressData);
        toast({ title: "地址修改成功" });
      } else {
        // 新增地址
        await addressApi.addAddress(addressData);
        toast({ title: "地址添加成功" });
      }

      // 重新加载地址列表
      await fetchAddresses();
      
      setAddressDialogOpen(false);
      setEditingAddress(null);
      setEditingIndex(null);
      setAddressFormError(null);
    } catch (error) {
      const message = error instanceof Error ? error.message : "操作失败";
      setAddressFormError(message);
      toast({ title: "操作失败", description: message, variant: "destructive" });
    }
  };

  // 防止弹窗打开时 body 右侧出现补偿空白，并记录当前计算值便于排查
  useEffect(() => {
    if (orderDialogOpen) {
      const bodyStyle = window.getComputedStyle(document.body);
      const htmlStyle = window.getComputedStyle(document.documentElement);
      const scrollBarWidth = window.innerWidth - document.documentElement.clientWidth;
      console.log("[Dialog] body padding-right:", bodyStyle.paddingRight, "html padding-right:", htmlStyle.paddingRight, "scrollbarWidth:", scrollBarWidth);

      const prevBodyPadding = document.body.style.paddingRight;
      const prevHtmlPadding = document.documentElement.style.paddingRight;
      document.body.style.paddingRight = "0px";
      document.documentElement.style.paddingRight = "0px";

      return () => {
        document.body.style.paddingRight = prevBodyPadding;
        document.documentElement.style.paddingRight = prevHtmlPadding;
      };
    }
  }, [orderDialogOpen]);

  const [profileDialogOpen, setProfileDialogOpen] = useState(false);
  const [userProfile, setUserProfile] = useState<UserProfile>({
    id: 0,
    nickname: "加载中...",
    phone: "",
    avatar: "https://images.unsplash.com/photo-1524504388940-b1c1722653e1?w=200&h=200&fit=crop",
    level_name: "普通会员",
    email: ""
  });

  // 会员等级名称映射
  const getLevelName = (level?: number): string => {
    const levelMap: { [key: number]: string } = {
      1: '普通会员',
      2: '银卡会员',
      3: '金卡会员',
      4: '黑金会员',
    };
    return levelMap[level || 1] || '普通会员';
  };

  const fetchProfile = async () => {
    try {
      const profile = await authApi.getProfile();
      setUserProfile(prev => ({
        ...prev,
        ...profile,
        // 如果后端没返回头像，保留默认
        avatar: profile.avatar || prev.avatar,
        // 根据level数字转换为level_name
        level_name: profile.level_name || getLevelName(profile.level)
      }));
    } catch (error) {
      console.error("Failed to fetch profile", error);
      // 如果获取失败（可能是token过期），清除登录状态
      if (error instanceof Error && error.message.includes("登录")) {
        clearCustomerToken();
        setIsAuthed(false);
      }
    }
  };

  // 加载地址列表
  const fetchAddresses = async () => {
    try {
      setAddressLoading(true);
      const data = await addressApi.getAddressList();
      const formattedAddresses: AddressForm[] = data.map(addr => ({
        id: addr.id,
        label: addr.tag || '其他',
        name: addr.receiver_name,
        phone: addr.receiver_phone,
        province: addr.province,
        city: addr.city,
        district: addr.district,
        detail: `${addr.province} ${addr.city} ${addr.district} ${addr.detail}`,
        isDefault: addr.is_default === 1,
      }));
      setAddresses(formattedAddresses);
    } catch (error) {
      console.error("Failed to fetch addresses", error);
    } finally {
      setAddressLoading(false);
    }
  };

  // 加载积分数据
  const fetchPoints = async () => {
    try {
      setPointsLoading(true);
      const overview = await pointsApi.getOverview();
      setPointsOverview(overview);
      
      const logsData = await pointsApi.getLogs(1, 10);
      setPointsLogs(logsData.records);
    } catch (error) {
      console.error("Failed to fetch points", error);
    } finally {
      setPointsLoading(false);
    }
  };

  // 加载优惠券数据
  const fetchCoupons = async () => {
    try {
      setCouponsLoading(true);
      const data = await couponApi.getMyCoupons();
      setMyCoupons(data);
    } catch (error) {
      console.error("Failed to fetch coupons", error);
    } finally {
      setCouponsLoading(false);
    }
  };

  // 加载订单数据
  const fetchOrders = async () => {
    try {
      setOrdersLoading(true);
      const data = await orderApi.getList(undefined, 1, 10);
      setOrders(data.records);
    } catch (error) {
      console.error("Failed to fetch orders", error);
    } finally {
      setOrdersLoading(false);
    }
  };

  // 发起仿真支付宝支付（打开收银台支持正常回调/重复回调/丢弃回调/篡改验签演示）
  const handlePayOrder = async (orderNo: string) => {
    try {
      const res = await payApi.create(orderNo, 2);
      const cashierPath = res.cashier_url || `/mock-pay/cashier.html?outTradeNo=${encodeURIComponent(orderNo)}`;
      const isLocalDevPort = ["5173", "8080", "3000"].includes(window.location.port);
      const fullUrl = cashierPath.startsWith("http")
        ? cashierPath
        : isLocalDevPort
          ? `${window.location.protocol}//${window.location.hostname}:8001${cashierPath}`
          : `${window.location.origin}${cashierPath}`;
      window.open(fullUrl, "_blank", "noopener,noreferrer");
      toast({
        title: "已打开仿真支付宝收银台",
        description: `订单 ${orderNo} 支付完成后可点击「同步状态」刷新`,
      });
    } catch (error) {
      toast({
        title: "拉起支付失败",
        description: error instanceof Error ? error.message : "请稍后重试",
        variant: "destructive",
      });
    }
  };

  // 主动同步支付状态（回调丢失时触发后端 queryTrade 自动补单）
  const handleSyncPayStatus = async (orderNo: string) => {
    try {
      const status = await payApi.getStatus(orderNo);
      await fetchOrders();
      if (status.pay_status === 1) {
        toast({
          title: "支付状态已同步：已支付",
          description: status.transaction_no ? `交易号：${status.transaction_no}` : "订单已进入待派送",
        });
      } else {
        toast({
          title: "当前仍为待支付",
          description: "请在仿真收银台完成付款后再同步",
        });
      }
    } catch (error) {
      toast({
        title: "查询支付状态失败",
        description: error instanceof Error ? error.message : "请稍后重试",
        variant: "destructive",
      });
    }
  };

  // 已支付订单申请退款（联动回补库存与退券）
  const handleRefundOrder = async (orderNo: string) => {
    if (!window.confirm(`确认对订单 ${orderNo} 申请退款吗？退款后将自动回补库存并退还优惠券。`)) {
      return;
    }
    try {
      const res = await payApi.refund(orderNo, "客户主动申请退款");
      toast({
        title: "退款成功",
        description: `退款单号：${res.refund_no}，库存与优惠券已回补`,
      });
      setOrderDialogOpen(false);
      await Promise.all([fetchOrders(), fetchCoupons(), fetchPoints()]);
    } catch (error) {
      toast({
        title: "退款失败",
        description: error instanceof Error ? error.message : "请稍后重试",
        variant: "destructive",
      });
    }
  };

  // 确认收货
  const handleConfirmReceive = async (orderNo: string) => {
    if (!window.confirm("确认已收到货物？确认后将获得积分奖励")) {
      return;
    }
    try {
      const result = await orderApi.confirm(orderNo);
      toast({
        title: "确认收货成功",
        description: `恭喜您获得 ${result.points_earned} 积分！`,
      });
      // 刷新数据
      fetchOrders();
      fetchPoints();
    } catch (error) {
      console.error("确认收货失败", error);
      toast({
        title: "确认收货失败",
        description: "请稍后重试",
        variant: "destructive",
      });
    }
  };

  useEffect(() => {
    if (isAuthed) {
      fetchProfile();
      fetchAddresses();
      fetchPoints();
      fetchCoupons();
      fetchOrders();
    }
  }, [isAuthed]);

  // 优惠券状态判断函数
  const getCouponStatus = (coupon: MyCoupon): "active" | "warning" | "disabled" => {
    if (coupon.status === 1 || coupon.status === 2 || coupon.status === 3) {
      return "disabled";
    }
    // 检查是否即将过期（3天内）
    if (coupon.expire_time) {
      const expireDate = new Date(coupon.expire_time);
      const now = new Date();
      const diffDays = Math.ceil((expireDate.getTime() - now.getTime()) / (1000 * 60 * 60 * 24));
      if (diffDays <= 3 && diffDays > 0) {
        return "warning";
      }
    }
    return "active";
  };

  // 优惠券类型名称
  const getCouponTypeName = (type: number): string => {
    const typeMap: { [key: number]: string } = {
      1: '满减券',
      2: '折扣券',
      3: '现金券',
    };
    return typeMap[type] || '优惠券';
  };

  // 优惠券描述
  const getCouponDesc = (coupon: MyCoupon): string => {
    if (coupon.type === 1 && coupon.threshold_amount && coupon.discount_amount) {
      return `满${coupon.threshold_amount}减${coupon.discount_amount}`;
    }
    if (coupon.type === 2 && coupon.discount_rate) {
      return `${(coupon.discount_rate * 10).toFixed(1)}折优惠`;
    }
    if (coupon.type === 3 && coupon.discount_amount) {
      return `立减${coupon.discount_amount}元`;
    }
    return '优惠券';
  };

  // 转换为展示用的优惠券格式
  const coupons = myCoupons.map(c => ({
    title: c.title,
    tag: getCouponTypeName(c.type),
    desc: getCouponDesc(c),
    expire: c.expire_time ? c.expire_time.split('T')[0] + ' 到期' : '长期有效',
    status: getCouponStatus(c),
  }));

  // 会员等级按累计获取积分计算，消费不降级
  const totalEarnedPoints = pointsOverview.total_earned;
  const currentBalance = pointsOverview.balance;
  const memberLevels = [
    { name: "普通", threshold: 0 },
    { name: "银卡", threshold: 1500 },
    { name: "金卡", threshold: 3000 },
    { name: "黑金", threshold: 6000 },
  ];

  // 订单状态名称映射
  const getOrderStatusName = (status: number): string => {
    const statusMap: { [key: number]: string } = {
      0: '待支付',
      1: '待发货',
      2: '配送中',
      3: '待确认',  // 司机已送达，等待用户确认收货
      4: '已完成',
      5: '已取消',
    };
    return statusMap[status] || '未知';
  };

  const filteredOrders =
    orderStatusFilter === "all"
      ? orders
      : orders.filter((o) => o.status === orderStatusFilter);

  const validCouponsCount = coupons.filter((c) => c.status !== "disabled").length;

  const orderStatusTabs: { key: number | "all"; label: string }[] = [
    { key: "all", label: "全部" },
    { key: 0, label: "待支付" },
    { key: 1, label: "待发货" },
    { key: 2, label: "配送中" },
    { key: 3, label: "待确认" },
    { key: 4, label: "已完成" },
  ];

  const getOrderStatusBadgeClass = (status: number) => {
    switch (status) {
      case 0:
        return "bg-amber-50 border-amber-200 text-amber-700";
      case 1:
        return "bg-sky-50 border-sky-200 text-sky-700";
      case 2:
        return "bg-blue-50 border-blue-200 text-blue-700";
      case 3:
        return "bg-indigo-50 border-indigo-200 text-indigo-700";
      case 4:
        return "bg-emerald-50 border-emerald-200 text-emerald-700";
      default:
        return "bg-stone-100 border-stone-200 text-stone-500";
    }
  };

  if (!isAuthed) {
    return (
      <div className="max-w-md mx-auto px-4 py-12">
        <Card className="border border-stone-200/80 bg-white shadow-sm rounded-2xl overflow-hidden">
          <CardHeader className="pb-4 border-b border-stone-100 bg-stone-50/50">
            <div className="flex items-center justify-between gap-3">
              <div>
                <CardTitle className="text-lg text-slate-900">账户中心</CardTitle>
                <CardDescription className="text-xs mt-0.5">登录以管理订单、优惠券与收货地址</CardDescription>
              </div>
              <div className="inline-flex rounded-full bg-stone-200/70 p-0.5">
                {[
                  { key: "login", label: "登录" },
                  { key: "register", label: "注册" },
                  { key: "reset", label: "重置" },
                ].map((tab) => (
                  <button
                    key={tab.key}
                    type="button"
                    onClick={() => setAuthTab(tab.key as "login" | "register" | "reset")}
                    className={`px-3 py-1 text-xs font-medium rounded-full transition-colors ${
                      authTab === tab.key
                        ? "bg-slate-900 text-white shadow-sm"
                        : "text-slate-600 hover:text-slate-900"
                    }`}
                  >
                    {tab.label}
                  </button>
                ))}
              </div>
            </div>
          </CardHeader>
          <CardContent className="pt-5">
            <form className="grid gap-3.5" onSubmit={handleAuthSubmit}>
              <div className="space-y-1.5">
                <p className="text-xs font-medium text-slate-600">手机号</p>
                <Input
                  value={authForm.phone}
                  onChange={(e) => setAuthForm((p) => ({ ...p, phone: e.target.value }))}
                  placeholder="请输入手机号"
                  className="h-9 rounded-lg border-stone-200"
                />
              </div>
              {authTab === "register" && (
                <div className="space-y-1.5">
                  <p className="text-xs font-medium text-slate-600">昵称（可选）</p>
                  <Input
                    value={authForm.nickname}
                    onChange={(e) => setAuthForm((p) => ({ ...p, nickname: e.target.value }))}
                    placeholder="请输入昵称"
                    className="h-9 rounded-lg border-stone-200"
                  />
                </div>
              )}
              <div className="space-y-1.5">
                <p className="text-xs font-medium text-slate-600">{authTab === "reset" ? "新密码" : "密码"}</p>
                <Input
                  type="password"
                  value={authForm.password}
                  onChange={(e) => setAuthForm((p) => ({ ...p, password: e.target.value }))}
                  placeholder={authTab === "reset" ? "请输入新密码" : "请输入密码"}
                  className="h-9 rounded-lg border-stone-200"
                />
              </div>
              {authTab === "register" && (
                <div className="space-y-1.5">
                  <p className="text-xs font-medium text-slate-600">确认密码</p>
                  <Input
                    type="password"
                    value={authForm.confirm}
                    onChange={(e) => setAuthForm((p) => ({ ...p, confirm: e.target.value }))}
                    placeholder="请再次输入密码"
                    className="h-9 rounded-lg border-stone-200"
                  />
                </div>
              )}
              {authError && (
                <p className="text-xs text-rose-600 bg-rose-50 border border-rose-100 rounded-lg px-3 py-2">{authError}</p>
              )}
              <div className="flex gap-2 pt-1">
                <Button
                  type="submit"
                  className="bg-slate-900 hover:bg-slate-800 text-white flex-1 h-9 rounded-lg"
                  disabled={authLoading}
                >
                  {authLoading ? "处理中..." : (
                    authTab === "login" ? "登录" :
                    authTab === "register" ? "注册账号" : "重置密码"
                  )}
                </Button>
                <Button
                  type="button"
                  variant="outline"
                  className="h-9 rounded-lg border-stone-200"
                  onClick={() => {
                    setAuthForm({ phone: "", password: "", confirm: "", nickname: "" });
                    setAuthError(null);
                  }}
                >
                  清空
                </Button>
              </div>
              <div className="flex items-center justify-between pt-2 border-t border-stone-100">
                {onBack ? (
                  <Button type="button" variant="ghost" size="sm" className="h-7 px-2 text-xs text-slate-600" onClick={onBack}>
                    <ArrowLeft className="h-3.5 w-3.5 mr-1" />
                    返回商城
                  </Button>
                ) : (
                  <span />
                )}
                <span className="text-[11px] text-slate-400">测试提示：先注册账号再登录</span>
              </div>
            </form>
          </CardContent>
        </Card>
      </div>
    );
  }

  return (
    <section className="max-w-7xl mx-auto px-4 sm:px-6 py-5">
      <div className="space-y-4">
        {/* 顶部紧凑账户概览条：个人信息 + 核心资产指标 + 快捷操作 */}
        <div className="rounded-2xl border border-stone-200/80 bg-white shadow-sm px-5 py-4">
          <div className="flex flex-col lg:flex-row lg:items-center lg:justify-between gap-4">
            {/* 左侧头像与基础资料 */}
            <div className="flex items-center gap-3.5 min-w-0">
              <Avatar className="h-12 w-12 ring-2 ring-stone-100 shrink-0">
                <AvatarImage src={userProfile.avatar} alt={userProfile.nickname} />
                <AvatarFallback className="bg-slate-900 text-white text-sm font-medium">
                  {userProfile.nickname?.slice(0, 2) || "会员"}
                </AvatarFallback>
              </Avatar>
              <div className="min-w-0">
                <div className="flex items-center gap-2 flex-wrap">
                  <span className="text-lg font-semibold text-slate-900 truncate">
                    {userProfile.nickname}
                  </span>
                  <button
                    type="button"
                    onClick={() => setDetailDialog("points")}
                    className="inline-flex items-center gap-1 rounded-full bg-amber-50 border border-amber-200/80 px-2.5 py-0.5 text-xs font-medium text-amber-800 hover:bg-amber-100 transition-colors"
                  >
                    <Crown className="h-3 w-3 text-amber-600" />
                    {userProfile.level_name || "普通会员"}
                  </button>
                  <button
                    type="button"
                    onClick={() => setProfileDialogOpen(true)}
                    className="inline-flex items-center gap-1 text-xs text-slate-400 hover:text-slate-700 transition-colors"
                    title="编辑个人资料"
                  >
                    <Edit className="h-3.5 w-3.5" />
                  </button>
                </div>
                <p className="text-xs text-slate-500 mt-0.5 truncate">
                  {userProfile.phone || "未绑定手机"} · {userProfile.email || "未绑定邮箱"}
                </p>
              </div>
            </div>

            {/* 中间紧凑数字指标条 */}
            <div className="grid grid-cols-4 gap-2 sm:gap-3 lg:border-x lg:border-stone-100 lg:px-6">
              <button
                type="button"
                onClick={() => setDetailDialog("points")}
                className="text-left rounded-xl px-3 py-1.5 hover:bg-stone-50 transition-colors"
              >
                <div className="text-[11px] text-slate-400 flex items-center gap-1">
                  <Sparkles className="h-3 w-3 text-amber-500" />
                  积分
                </div>
                <div className="text-base font-bold text-slate-900 tabular-nums mt-0.5">
                  {pointsOverview.balance.toLocaleString()}
                </div>
              </button>
              <button
                type="button"
                onClick={() => setDetailDialog("coupon")}
                className="text-left rounded-xl px-3 py-1.5 hover:bg-stone-50 transition-colors"
              >
                <div className="text-[11px] text-slate-400 flex items-center gap-1">
                  <Ticket className="h-3 w-3 text-amber-600" />
                  可用券
                </div>
                <div className="text-base font-bold text-slate-900 tabular-nums mt-0.5">
                  {validCouponsCount}
                  <span className="text-xs font-normal text-slate-400 ml-0.5">张</span>
                </div>
              </button>
              <div className="rounded-xl px-3 py-1.5">
                <div className="text-[11px] text-slate-400 flex items-center gap-1">
                  <Package className="h-3 w-3 text-slate-500" />
                  订单
                </div>
                <div className="text-base font-bold text-slate-900 tabular-nums mt-0.5">
                  {orders.length}
                  <span className="text-xs font-normal text-slate-400 ml-0.5">笔</span>
                </div>
              </div>
              <div className="rounded-xl px-3 py-1.5">
                <div className="text-[11px] text-slate-400 flex items-center gap-1">
                  <MapPin className="h-3 w-3 text-slate-500" />
                  地址
                </div>
                <div className="text-base font-bold text-slate-900 tabular-nums mt-0.5">
                  {addresses.length}
                  <span className="text-xs font-normal text-slate-400 ml-0.5">个</span>
                </div>
              </div>
            </div>

            {/* 右侧动作区 */}
            <div className="flex items-center gap-2 shrink-0">
              <Button
                size="sm"
                variant="outline"
                className="h-8 rounded-full border-amber-200 bg-amber-50/80 text-amber-800 hover:bg-amber-100 text-xs px-3"
                onClick={() => setCouponCenterOpen(true)}
              >
                <Gift className="h-3.5 w-3.5 mr-1" />
                领券中心
              </Button>
              {onBack && (
                <Button
                  size="sm"
                  variant="outline"
                  className="h-8 rounded-full border-stone-200 text-slate-700 hover:bg-stone-100 text-xs px-3"
                  onClick={onBack}
                >
                  <ArrowLeft className="h-3.5 w-3.5 mr-1" />
                  返回商城
                </Button>
              )}
              <Button
                size="sm"
                variant="ghost"
                className="h-8 rounded-full text-slate-500 hover:text-rose-600 hover:bg-rose-50 text-xs px-2.5"
                onClick={handleLogout}
              >
                <LogOut className="h-3.5 w-3.5 mr-1" />
                退出
              </Button>
            </div>
          </div>
        </div>

        {/* 主体两栏：左 8 列核心订单，右 4 列收货地址 + 券与积分 */}
        <div className="grid lg:grid-cols-12 gap-4 items-start">
          {/* 左侧：我的订单 */}
          <div ref={ordersRef} className="lg:col-span-8">
            <Card className="border border-stone-200/80 bg-white shadow-sm rounded-2xl overflow-hidden">
              <CardHeader className="px-5 py-3.5 border-b border-stone-100 flex flex-col sm:flex-row sm:items-center sm:justify-between gap-2.5 space-y-0">
                <div className="flex items-center gap-2">
                  <History className="h-4 w-4 text-slate-700" />
                  <CardTitle className="text-base font-semibold text-slate-900">我的订单</CardTitle>
                  <span className="text-xs text-slate-400">({filteredOrders.length})</span>
                </div>
                <div className="flex items-center gap-1.5 flex-wrap">
                  {orderStatusTabs.map((tab) => (
                    <button
                      key={String(tab.key)}
                      type="button"
                      onClick={() => setOrderStatusFilter(tab.key)}
                      className={`px-2.5 py-1 rounded-full text-xs font-medium transition-colors ${
                        orderStatusFilter === tab.key
                          ? "bg-slate-900 text-white"
                          : "bg-stone-100 text-slate-600 hover:bg-stone-200/70"
                      }`}
                    >
                      {tab.label}
                    </button>
                  ))}
                  <Button
                    variant="ghost"
                    size="icon"
                    className="h-7 w-7 rounded-full text-slate-400 hover:text-slate-700"
                    onClick={fetchOrders}
                    title="刷新订单"
                  >
                    <RefreshCw className={`h-3.5 w-3.5 ${ordersLoading ? "animate-spin" : ""}`} />
                  </Button>
                </div>
              </CardHeader>
              <CardContent className="p-0">
                <Table>
                  <TableHeader>
                    <TableRow className="bg-stone-50/70 hover:bg-stone-50/70 border-stone-100">
                      <TableHead className="pl-5 h-9 text-xs font-medium text-slate-500">订单号 / 下单时间</TableHead>
                      <TableHead className="h-9 text-xs font-medium text-slate-500">金额</TableHead>
                      <TableHead className="h-9 text-xs font-medium text-slate-500">状态</TableHead>
                      <TableHead className="pr-5 h-9 text-xs font-medium text-slate-500 text-right">操作</TableHead>
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {filteredOrders.length === 0 ? (
                      <TableRow>
                        <TableCell colSpan={4} className="text-center py-12">
                          <div className="flex flex-col items-center gap-2 text-slate-400">
                            <Package className="h-8 w-8 text-stone-300" />
                            <p className="text-sm text-slate-500">
                              {orderStatusFilter === "all" ? "暂无订单记录" : "当前状态下暂无订单"}
                            </p>
                            {onBack && orderStatusFilter === "all" && (
                              <Button
                                size="sm"
                                className="mt-1 h-8 rounded-full bg-slate-900 hover:bg-slate-800 text-white text-xs px-4"
                                onClick={onBack}
                              >
                                去商城选购瓷砖
                              </Button>
                            )}
                          </div>
                        </TableCell>
                      </TableRow>
                    ) : (
                      filteredOrders.map((order) => (
                        <TableRow
                          key={order.order_no}
                          className="hover:bg-stone-50/70 cursor-pointer border-stone-100"
                          onClick={() => {
                            setActiveOrder(order);
                            setOrderDialogOpen(true);
                          }}
                        >
                          <TableCell className="pl-5 py-3">
                            <div className="font-mono text-xs font-medium text-slate-900">
                              {order.order_no}
                            </div>
                            <div className="text-[11px] text-slate-400 mt-0.5">
                              {order.create_time?.replace("T", " ").slice(0, 16) || "-"} · {order.items?.length || 0} 件商品
                            </div>
                          </TableCell>
                          <TableCell className="py-3 font-semibold text-sm text-slate-900 tabular-nums">
                            ¥{order.payable_amount?.toFixed(2) || "0.00"}
                          </TableCell>
                          <TableCell className="py-3">
                            <Badge
                              variant="outline"
                              className={`text-[11px] font-medium ${getOrderStatusBadgeClass(order.status)}`}
                            >
                              {getOrderStatusName(order.status)}
                            </Badge>
                          </TableCell>
                          <TableCell className="pr-5 py-3 text-right">
                            <div className="inline-flex items-center justify-end gap-1.5 flex-wrap">
                              {order.status === 0 && (
                                <>
                                  <Button
                                    size="sm"
                                    className="h-7 px-2.5 text-xs rounded-lg bg-blue-600 hover:bg-blue-700 text-white"
                                    onClick={(e) => {
                                      e.stopPropagation();
                                      handlePayOrder(order.order_no);
                                    }}
                                  >
                                    去支付
                                  </Button>
                                  <Button
                                    size="sm"
                                    variant="outline"
                                    className="h-7 px-2.5 text-xs rounded-lg border-stone-200 text-slate-600 hover:bg-stone-100"
                                    onClick={(e) => {
                                      e.stopPropagation();
                                      handleSyncPayStatus(order.order_no);
                                    }}
                                  >
                                    同步状态
                                  </Button>
                                </>
                              )}
                              {(order.status === 1 || order.status === 2) && (
                                <Button
                                  size="sm"
                                  variant="outline"
                                  className="h-7 px-2.5 text-xs rounded-lg border-rose-200 text-rose-600 hover:bg-rose-50"
                                  onClick={(e) => {
                                    e.stopPropagation();
                                    handleRefundOrder(order.order_no);
                                  }}
                                >
                                  申请退款
                                </Button>
                              )}
                              {order.status === 3 && (
                                <Button
                                  size="sm"
                                  className="h-7 px-2.5 text-xs rounded-lg bg-emerald-600 hover:bg-emerald-700 text-white"
                                  onClick={(e) => {
                                    e.stopPropagation();
                                    handleConfirmReceive(order.order_no);
                                  }}
                                >
                                  确认收货
                                </Button>
                              )}
                              <span className="text-xs text-slate-400 inline-flex items-center ml-1">
                                详情
                                <ChevronRight className="h-3.5 w-3.5" />
                              </span>
                            </div>
                          </TableCell>
                        </TableRow>
                      ))
                    )}
                  </TableBody>
                </Table>
              </CardContent>
            </Card>
          </div>

          {/* 右侧：优惠券/积分合一卡片 + 收货地址 */}
          <div className="lg:col-span-4 space-y-4">
            {/* 优惠券 & 积分紧凑 Tab 卡片 */}
            <Card className="border border-stone-200/80 bg-white shadow-sm rounded-2xl overflow-hidden">
              <div className="px-4 py-2.5 border-b border-stone-100 flex items-center justify-between gap-2">
                <div className="inline-flex rounded-full bg-stone-100 p-0.5">
                  <button
                    type="button"
                    onClick={() => setAssetTab("coupon")}
                    className={`px-3 py-1 rounded-full text-xs font-medium transition-colors ${
                      assetTab === "coupon"
                        ? "bg-white text-slate-900 shadow-sm"
                        : "text-slate-500 hover:text-slate-800"
                    }`}
                  >
                    优惠券 ({coupons.length})
                  </button>
                  <button
                    type="button"
                    onClick={() => setAssetTab("points")}
                    className={`px-3 py-1 rounded-full text-xs font-medium transition-colors ${
                      assetTab === "points"
                        ? "bg-white text-slate-900 shadow-sm"
                        : "text-slate-500 hover:text-slate-800"
                    }`}
                  >
                    积分 ({pointsOverview.balance})
                  </button>
                </div>
                <button
                  type="button"
                  onClick={() => setDetailDialog(assetTab)}
                  className="text-xs text-slate-500 hover:text-slate-900 inline-flex items-center"
                >
                  全部
                  <ChevronRight className="h-3.5 w-3.5" />
                </button>
              </div>

              <CardContent className="p-4">
                {assetTab === "coupon" ? (
                  coupons.length === 0 ? (
                    <div className="flex items-center justify-between rounded-xl border border-dashed border-stone-200 bg-stone-50/60 px-3.5 py-4">
                      <div>
                        <p className="text-sm font-medium text-slate-700">暂无优惠券</p>
                        <p className="text-xs text-slate-400 mt-0.5">新用户可前往领券中心领取</p>
                      </div>
                      <Button
                        size="sm"
                        className="h-7 rounded-full bg-amber-600 hover:bg-amber-700 text-white text-xs px-3"
                        onClick={() => setCouponCenterOpen(true)}
                      >
                        去领券
                      </Button>
                    </div>
                  ) : (
                    <div className="space-y-2.5">
                      {coupons.slice(0, 3).map((coupon, idx) => (
                        <div
                          key={`${coupon.title}-${idx}`}
                          className={`rounded-xl border px-3.5 py-2.5 flex items-center justify-between gap-3 ${
                            coupon.status === "warning"
                              ? "border-amber-200 bg-amber-50/50"
                              : coupon.status === "disabled"
                                ? "border-stone-200 bg-stone-50 opacity-70"
                                : "border-stone-200/80 bg-stone-50/40"
                          }`}
                        >
                          <div className="min-w-0">
                            <div className="flex items-center gap-1.5">
                              <span className="text-sm font-semibold text-slate-900 truncate">
                                {coupon.title}
                              </span>
                              <Badge variant="outline" className="text-[10px] px-1.5 py-0 border-stone-200 bg-white text-slate-600 shrink-0">
                                {coupon.tag}
                              </Badge>
                            </div>
                            <p className="text-xs text-slate-500 mt-0.5 truncate">
                              {coupon.desc} · {coupon.expire}
                            </p>
                          </div>
                          {onBack && coupon.status !== "disabled" && (
                            <Button
                              size="sm"
                              variant="ghost"
                              className="h-7 px-2 text-xs text-amber-700 hover:bg-amber-100/70 shrink-0"
                              onClick={onBack}
                            >
                              去使用
                            </Button>
                          )}
                        </div>
                      ))}
                    </div>
                  )
                ) : (
                  <div className="space-y-3">
                    <div className="rounded-xl bg-stone-50 border border-stone-200/70 p-3.5">
                      <div className="flex items-baseline justify-between">
                        <div>
                          <p className="text-[11px] text-slate-500">当前可用积分</p>
                          <p className="text-2xl font-bold text-slate-900 tabular-nums">
                            {pointsOverview.balance.toLocaleString()}
                          </p>
                        </div>
                        <div className="text-right">
                          <p className="text-[11px] text-slate-500">可抵扣</p>
                          <p className="text-base font-semibold text-amber-700 tabular-nums">
                            ¥{(pointsOverview.balance / 10).toFixed(0)}
                          </p>
                        </div>
                      </div>
                      <div className="mt-2.5 space-y-1.5">
                        <div className="flex items-center justify-between text-[11px] text-slate-500">
                          <span>累计获取 {pointsOverview.total_earned.toLocaleString()}</span>
                          <span>累计消耗 {pointsOverview.total_spent.toLocaleString()}</span>
                        </div>
                        <Progress
                          className="h-1.5"
                          value={
                            pointsOverview.total_earned > 0
                              ? (pointsOverview.balance / pointsOverview.total_earned) * 100
                              : 0
                          }
                        />
                      </div>
                    </div>

                    <div className="space-y-1.5">
                      {pointsLogs.slice(0, 3).map((log) => (
                        <div
                          key={log.id}
                          className="flex items-center justify-between rounded-lg border border-stone-100 px-3 py-2 text-xs"
                        >
                          <div className="min-w-0">
                            <p className="font-medium text-slate-800 truncate">
                              {log.remark || getSourceTypeName(log.source_type)}
                            </p>
                            <p className="text-[11px] text-slate-400">
                              {log.create_time?.split(" ")[0]} · 余额 {log.balance_after}
                            </p>
                          </div>
                          <span
                            className={`font-semibold tabular-nums shrink-0 ml-2 ${
                              log.change_amount >= 0 ? "text-emerald-600" : "text-rose-500"
                            }`}
                          >
                            {log.change_amount >= 0 ? `+${log.change_amount}` : log.change_amount}
                          </span>
                        </div>
                      ))}
                      {pointsLogs.length === 0 && (
                        <p className="text-center text-xs text-slate-400 py-2">暂无积分变动记录</p>
                      )}
                    </div>
                  </div>
                )}
              </CardContent>
            </Card>

            {/* 收货地址 */}
            <div ref={addressRef}>
              <Card className="border border-stone-200/80 bg-white shadow-sm rounded-2xl overflow-hidden">
                <CardHeader className="px-4 py-3 border-b border-stone-100 flex-row items-center justify-between space-y-0">
                  <div className="flex items-center gap-2">
                    <MapPin className="h-4 w-4 text-slate-700" />
                    <CardTitle className="text-sm font-semibold text-slate-900">收货地址</CardTitle>
                    <span className="text-xs text-slate-400">({addresses.length})</span>
                  </div>
                  <Button
                    size="sm"
                    variant="outline"
                    className="h-7 rounded-full border-stone-200 text-xs px-2.5"
                    onClick={openAddAddress}
                  >
                    <Plus className="h-3.5 w-3.5 mr-0.5" />
                    新增
                  </Button>
                </CardHeader>
                <CardContent className="p-4">
                  {addresses.length === 0 ? (
                    <div className="flex items-center justify-between rounded-xl border border-dashed border-stone-200 bg-stone-50/60 px-3.5 py-4">
                      <div>
                        <p className="text-sm font-medium text-slate-700">暂无收货地址</p>
                        <p className="text-xs text-slate-400 mt-0.5">支持工地 / 公司 / 家庭地址</p>
                      </div>
                      <Button
                        size="sm"
                        variant="outline"
                        className="h-7 rounded-full text-xs border-stone-300"
                        onClick={openAddAddress}
                      >
                        添加地址
                      </Button>
                    </div>
                  ) : (
                    <div className="space-y-2.5">
                      {addresses.map((address, idx) => (
                        <div
                          key={`${address.detail}-${idx}`}
                          className="rounded-xl border border-stone-200/80 bg-stone-50/40 px-3.5 py-3 space-y-1.5 hover:bg-stone-50 transition-colors"
                        >
                          <div className="flex items-center justify-between gap-2">
                            <div className="flex items-center gap-1.5 min-w-0">
                              <span className="text-sm font-semibold text-slate-900 truncate">
                                {address.name}
                              </span>
                              <span className="text-xs text-slate-500">{address.phone}</span>
                            </div>
                            <div className="flex items-center gap-1 shrink-0">
                              <Badge variant="outline" className="text-[10px] px-1.5 py-0 bg-white border-stone-200 text-slate-600">
                                {address.label}
                              </Badge>
                              {address.isDefault && (
                                <Badge className="text-[10px] px-1.5 py-0 bg-emerald-50 text-emerald-700 border border-emerald-200 shadow-none">
                                  默认
                                </Badge>
                              )}
                            </div>
                          </div>
                          <div className="flex items-end justify-between gap-2">
                            <p className="text-xs text-slate-600 leading-relaxed">{address.detail}</p>
                            <button
                              type="button"
                              className="text-xs text-blue-600 hover:text-blue-700 shrink-0"
                              onClick={() => openEditAddress(address, idx)}
                            >
                              修改
                            </button>
                          </div>
                        </div>
                      ))}
                    </div>
                  )}
                </CardContent>
              </Card>
            </div>
          </div>
        </div>
      </div>

      <Dialog open={detailDialog === "points"} onOpenChange={(open) => setDetailDialog(open ? "points" : null)} modal={false}>
        <DialogContent className="sm:max-w-lg bg-white/95 backdrop-blur">
          <DialogHeader>
            <DialogTitle>会员等级与积分明细</DialogTitle>
            <DialogDescription>按累计获取积分自动升级，消费积分不降级</DialogDescription>
          </DialogHeader>
          <div className="space-y-3">
            <div className="rounded-2xl border border-indigo-100 bg-indigo-50/80 p-4">
              <div className="flex items-center justify-between">
                <div>
                  <p className="text-sm text-gray-600">当前积分</p>
                  <p className="text-2xl font-bold text-indigo-700">{currentBalance.toLocaleString()}</p>
                </div>
                <div className="text-right text-sm text-gray-600">
                  下一级：{
                    memberLevels.find((l) => totalEarnedPoints < l.threshold)?.name ?? "已是最高等级"
                  }
                </div>
              </div>
              <div className="mt-3 space-y-2">
                {memberLevels.map((level, idx) => {
                  // 会员等级按累计获取积分判断
                  const progress = level.threshold === 0 ? 100 : Math.min(100, (totalEarnedPoints / level.threshold) * 100);
                  const isCurrentLevel =
                    idx === memberLevels.length - 1
                      ? totalEarnedPoints >= level.threshold
                      : totalEarnedPoints >= level.threshold && totalEarnedPoints < memberLevels[idx + 1].threshold;
                  const nextThreshold = memberLevels[idx + 1]?.threshold;
                  const gap =
                    nextThreshold && totalEarnedPoints < nextThreshold ? nextThreshold - totalEarnedPoints : 0;
                  return (
                    <div key={level.name} className="rounded-xl bg-white/70 border border-indigo-100 p-3 space-y-2">
                      <div className="flex items-center justify-between">
                        <div className="flex items-center gap-2">
                          <Badge
                            variant={isCurrentLevel ? "default" : "outline"}
                            className={isCurrentLevel ? "bg-indigo-600 text-white" : "border-indigo-200 text-indigo-700"}
                          >
                            {level.name}
                          </Badge>
                          <span className="text-xs text-gray-500">达标 {level.threshold} 分</span>
                        </div>
                        {gap > 0 && isCurrentLevel && (
                          <span className="text-xs text-amber-600">还差 {gap} 分升至 {memberLevels[idx + 1].name}</span>
                        )}
                        {idx === memberLevels.length - 1 && isCurrentLevel && (
                          <span className="text-xs text-emerald-600">已是最高等级</span>
                        )}
                      </div>
                      <Progress value={progress} />
                    </div>
                  );
                })}
              </div>
            </div>
          </div>
          <div className="space-y-3">
            {pointsLogs.length === 0 ? (
              <div className="text-center text-gray-500 py-4">暂无积分记录</div>
            ) : (
              pointsLogs.map((log) => (
                <div key={log.id} className="rounded-xl border border-gray-100 px-4 py-3 flex items-center justify-between">
                  <div>
                    <p className="text-sm font-semibold text-gray-900">{log.remark || getSourceTypeName(log.source_type)}</p>
                    <p className="text-xs text-gray-500">变动后余额：{log.balance_after}</p>
                  </div>
                  <div className="text-right">
                    <p className={`text-sm font-bold ${log.change_amount >= 0 ? "text-emerald-600" : "text-rose-500"}`}>
                      {log.change_amount >= 0 ? `+${log.change_amount}` : log.change_amount}
                    </p>
                    <p className="text-xs text-gray-500">{log.create_time?.split('T')[0]}</p>
                  </div>
                </div>
              ))
            )}
          </div>
          <DialogFooter>
            <Button variant="ghost" onClick={() => setDetailDialog(null)}>关闭</Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      <Dialog open={detailDialog === "coupon"} onOpenChange={(open) => setDetailDialog(open ? "coupon" : null)} modal={false}>
        <DialogContent className="sm:max-w-lg bg-white/95 backdrop-blur">
          <DialogHeader>
            <DialogTitle>我的优惠券</DialogTitle>
            <DialogDescription>查看可用与历史优惠券</DialogDescription>
          </DialogHeader>
          <div className="flex gap-2 mb-3">
            {[
              { key: "all", label: "全部" },
              { key: "valid", label: "有效" },
              { key: "invalid", label: "失效" },
            ].map((tab) => (
              <Button
                key={tab.key}
                variant={couponFilter === tab.key ? "default" : "outline"}
                size="sm"
                onClick={() => setCouponFilter(tab.key as "all" | "valid" | "invalid")}
              >
                {tab.label}
              </Button>
            ))}
          </div>
          <div className="space-y-3">
            {coupons
              .filter((coupon) => {
                if (couponFilter === "all") return true;
                if (couponFilter === "valid") return coupon.status !== "disabled";
                return coupon.status === "disabled";
              })
              .map((coupon) => (
                <div key={`log-${coupon.title}`} className="rounded-xl border border-gray-100 px-4 py-3">
                  <div className="flex items-center justify-between">
                    <p className="text-sm font-semibold text-gray-900">{coupon.title}</p>
                    <Badge variant="outline" className="border-dashed border-gray-300 bg-white/60 text-gray-700">
                      {coupon.tag}
                    </Badge>
                  </div>
                  <p className="text-xs text-gray-500 mt-1">{coupon.desc}</p>
                  <p className="text-xs text-gray-400">有效期：{coupon.expire}</p>
                </div>
              ))}
          </div>
          <DialogFooter>
            <Button variant="ghost" onClick={() => setDetailDialog(null)}>关闭</Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>


      <Dialog open={addressDialogOpen} onOpenChange={setAddressDialogOpen} modal={false}>
        <DialogContent className="sm:max-w-lg bg-white/95 backdrop-blur">
          <DialogHeader>
            <DialogTitle>{editingIndex === null ? "添加收货地址" : "修改收货地址"}</DialogTitle>
            <DialogDescription>下单时可快速选择常用工地、公司或家庭地址</DialogDescription>
          </DialogHeader>
          <div className="space-y-3">
            <div className="grid grid-cols-2 gap-3">
              <div>
                <p className="text-xs text-gray-500 mb-1">标签（家/公司/工地）</p>
                <Input
                  value={editingAddress?.label ?? ""}
                  onChange={(e) => setEditingAddress((prev) => prev ? { ...prev, label: e.target.value } : prev)}
                  placeholder="家"
                />
              </div>
              <div>
                <p className="text-xs text-gray-500 mb-1">收货人</p>
                <Input
                  value={editingAddress?.name ?? ""}
                  onChange={(e) => setEditingAddress((prev) => prev ? { ...prev, name: e.target.value } : prev)}
                  placeholder="姓名"
                />
              </div>
            </div>
            <div>
              <p className="text-xs text-gray-500 mb-1">手机号</p>
              <Input
                value={editingAddress?.phone ?? ""}
                onChange={(e) => setEditingAddress((prev) => prev ? { ...prev, phone: e.target.value } : prev)}
                placeholder="13800000000"
              />
            </div>
            <div>
              <p className="text-xs text-gray-500 mb-1">详细地址</p>
              <Input
                value={editingAddress?.detail ?? ""}
                onChange={(e) => setEditingAddress((prev) => prev ? { ...prev, detail: e.target.value } : prev)}
                placeholder="省市区 + 详细街道门牌号"
              />
            </div>
            <div className="flex items-center justify-between rounded-lg border border-gray-100 px-3 py-2">
              <span className="text-sm text-gray-700">设为默认地址</span>
              <Switch
                checked={editingAddress?.isDefault ?? false}
                onCheckedChange={(checked) =>
                  setEditingAddress((prev) => prev ? { ...prev, isDefault: checked } : prev)
                }
              />
            </div>
            {addressFormError && <p className="text-xs text-rose-500">{addressFormError}</p>}
          </div>
          <DialogFooter>
            <Button variant="ghost" onClick={() => setAddressDialogOpen(false)}>取消</Button>
            <Button onClick={saveAddress}>保存</Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      {orderDialogOpen && (
        <div
          className="fixed inset-0 z-40 bg-black/60 backdrop-blur-sm"
          onClick={() => setOrderDialogOpen(false)}
        />
      )}

      <Dialog open={orderDialogOpen} onOpenChange={setOrderDialogOpen} modal={false}>
        <DialogContent className="sm:max-w-3xl bg-white/95 backdrop-blur">
          <DialogHeader className="space-y-2">
            <div className="flex items-center justify-between">
              <DialogTitle>订单详情</DialogTitle>
            </div>
            <div className="flex items-center justify-between gap-3">
              <DialogDescription className="text-gray-500">
                {activeOrder ? `${activeOrder.order_no} · ${activeOrder.create_time}` : ""}
              </DialogDescription>
              {activeOrder ? (
                <Badge variant="outline" className={`${
                  activeOrder.status === 3 ? 'text-teal-700 border-teal-200 bg-teal-50' :
                  activeOrder.status === 4 || activeOrder.status === 5 ? 'text-gray-500 border-gray-200 bg-gray-50' :
                  'text-amber-700 border-amber-200 bg-amber-50'
                }`}>
                  {getOrderStatusName(activeOrder.status)}
                </Badge>
              ) : null}
            </div>
          </DialogHeader>

          {activeOrder && (
            <div className="space-y-6">
              <Card className="border border-gray-100">
                <CardContent className="p-4 space-y-2">
                  <div className="flex items-center justify-between">
                    <span className="text-sm text-gray-500">订单金额</span>
                    <span className="text-xl font-bold text-gray-900">¥{activeOrder.payable_amount?.toFixed(2) || '0.00'}</span>
                  </div>
                  <div className="flex items-center justify-between">
                    <span className="text-sm text-gray-500">订单状态</span>
                    <span className="text-sm text-gray-700">{getOrderStatusName(activeOrder.status)}</span>
                  </div>
                  <div className="flex items-center justify-between">
                    <span className="text-sm text-gray-500">下单时间</span>
                    <span className="text-sm text-gray-700">{activeOrder.create_time || '-'}</span>
                  </div>
                </CardContent>
              </Card>

              <div>
                <h4 className="text-sm font-semibold text-gray-900 mb-3 flex items-center gap-2">
                  <Truck className="h-4 w-4 text-indigo-500" />
                  商品明细
                </h4>
                <div className="space-y-2">
                  {activeOrder.items?.map((item, idx) => (
                    <div key={idx} className="flex items-center gap-3 rounded-xl border border-gray-100 p-3">
                      {item.picture && (
                        <img src={item.picture} alt={item.model} className="w-12 h-12 rounded object-cover" />
                      )}
                      <div className="flex-1">
                        <p className="text-sm font-medium text-gray-900">{item.model}</p>
                        <p className="text-xs text-gray-500">数量: {item.amount}</p>
                      </div>
                    </div>
                  ))}
                  {(!activeOrder.items || activeOrder.items.length === 0) && (
                    <p className="text-sm text-gray-500 text-center py-4">暂无商品信息</p>
                  )}
                </div>
              </div>

            </div>
          )}

          <DialogFooter className="mt-4 gap-2">
            {activeOrder?.status === 0 && (
              <>
                <Button variant="outline" onClick={() => handleSyncPayStatus(activeOrder.order_no)}>
                  同步支付状态
                </Button>
                <Button className="bg-blue-600 hover:bg-blue-700 text-white" onClick={() => handlePayOrder(activeOrder.order_no)}>
                  前往支付宝收银台
                </Button>
              </>
            )}
            {(activeOrder?.status === 1 || activeOrder?.status === 2) && (
              <Button variant="destructive" onClick={() => handleRefundOrder(activeOrder.order_no)}>
                申请退款
              </Button>
            )}
            <Button variant="ghost" onClick={() => setOrderDialogOpen(false)}>
              关闭
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
      <ProfileEditDialog
        open={profileDialogOpen}
        onOpenChange={setProfileDialogOpen}
        currentUser={userProfile}
        onSuccess={fetchProfile}
      />
      
      <CouponCenter
        isOpen={couponCenterOpen}
        onClose={() => setCouponCenterOpen(false)}
      />
    </section>
  );
};

export default UserDashboard;
