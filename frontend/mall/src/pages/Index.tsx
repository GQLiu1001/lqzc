import { useState, useEffect, useMemo } from "react";
import {
  Search,
  ShoppingCart,
  Phone,
  MapPin,
  Loader2,
  Plus,
  Minus,
  Settings,
  UserRound,
  Ticket,
  X,
  Sparkles,
  ShieldCheck,
  Truck,
  PackageCheck,
  ArrowUpDown
} from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Badge } from "@/components/ui/badge";
import { PurchaseDialog } from "@/components/PurchaseDialog";
import { CartDialog } from "@/components/CartDialog";
import { CartDropdown } from "@/components/CartDropdown";
import { CouponCenter } from "@/components/CouponCenter";
import { Toaster } from "@/components/ui/toaster";
import AIAssistant from "@/components/AIAssistant";
import UserDashboard from "@/components/UserDashboard";
import { useToast } from "@/hooks/use-toast";
import { mallApi, cartApi, Product, surfaceMap, categoryMap, isLoggedIn } from "@/lib/api";

type SortMode = "default" | "price-asc" | "price-desc" | "stock-desc";

const BACKGROUND_IMAGES = [
  "https://pub-061d1fd03ea74e68849f186c401fde40.r2.dev/unnamed3.png",
  "https://pub-061d1fd03ea74e68849f186c401fde40.r2.dev/unnamed2.png",
  "https://pub-061d1fd03ea74e68849f186c401fde40.r2.dev/unnamed1.png",
  "https://pub-061d1fd03ea74e68849f186c401fde40.r2.dev/unnamed4.png",
  "https://pub-061d1fd03ea74e68849f186c401fde40.r2.dev/unnamed5.png",
  "https://pub-061d1fd03ea74e68849f186c401fde40.r2.dev/unnamed6.png"
];

const CATEGORIES = ["全部", "墙砖", "地砖", "胶", "洁具"];
const SURFACE_TYPES = ["全部", "抛光", "哑光", "釉面", "通体大理石", "微晶石", "岩板"];
const FALLBACK_IMG =
  "https://images.unsplash.com/photo-1615971677499-5467cbab01c2?w=600&h=450&fit=crop";

const Index = () => {
  const [selectedCategory, setSelectedCategory] = useState("全部");
  const [selectedSurface, setSelectedSurface] = useState("全部");
  const [sortMode, setSortMode] = useState<SortMode>("default");
  const [searchTerm, setSearchTerm] = useState("");
  const [purchaseDialogOpen, setPurchaseDialogOpen] = useState(false);
  const [selectedProduct, setSelectedProduct] = useState<Product | null>(null);
  const [cartDialogOpen, setCartDialogOpen] = useState(false);
  const [couponOpen, setCouponOpen] = useState(false);
  const [products, setProducts] = useState<Product[]>([]);
  const [loading, setLoading] = useState(true);
  const [total, setTotal] = useState(0);
  const [currentPage, setCurrentPage] = useState(1);
  const [productQuantities, setProductQuantities] = useState<Record<string, number>>({});
  const [addingToCart, setAddingToCart] = useState<string | null>(null);
  const [cartItems, setCartItems] = useState<Record<string, number>>({});
  const [currentBgImage, setCurrentBgImage] = useState(0);
  const [activeSection, setActiveSection] = useState<"mall" | "user">("mall");
  const pageSize = 12;

  const { toast } = useToast();

  const fetchCartItems = async () => {
    if (!isLoggedIn()) {
      setCartItems({});
      return;
    }
    try {
      const cartData = await cartApi.getCart();
      const cartMap: Record<string, number> = {};
      if (Array.isArray(cartData)) {
        cartData.forEach((item) => {
          if (item && item.model && typeof item.amount === "number") {
            cartMap[item.model] = item.amount;
          }
        });
      }
      setCartItems(cartMap);
    } catch (error) {
      console.error("获取购物车失败:", error);
      setCartItems({});
    }
  };

  const fetchProducts = async (page = currentPage) => {
    try {
      setLoading(true);
      const response = await mallApi.getProductList({
        current: page,
        size: pageSize,
        category: selectedCategory,
        surface: selectedSurface
      });

      if (page === 1) {
        setProducts(response.records || []);
      } else {
        setProducts((prev) => {
          const existing = new Set(prev.map((p) => p.model));
          const appended = (response.records || []).filter((p) => !existing.has(p.model));
          return [...prev, ...appended];
        });
      }
      setTotal(response.total || 0);
      await fetchCartItems();
    } catch (error) {
      console.error("获取商品列表失败:", error);
      toast({
        title: "获取商品列表失败",
        description: error instanceof Error ? error.message : "请稍后重试",
        variant: "destructive"
      });
    } finally {
      setLoading(false);
    }
  };

  // 筛选条件变化时拉取第 1 页（同时承担首次挂载拉取，避免双重请求）
  useEffect(() => {
    setCurrentPage(1);
    fetchProducts(1);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [selectedCategory, selectedSurface]);

  // 加载更多分页
  useEffect(() => {
    if (currentPage > 1) {
      fetchProducts(currentPage);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [currentPage]);

  // Hero 背景柔和轮播
  useEffect(() => {
    const interval = setInterval(() => {
      setCurrentBgImage((prev) => (prev + 1) % BACKGROUND_IMAGES.length);
    }, 5000);
    return () => clearInterval(interval);
  }, []);

  const displayedProducts = useMemo(() => {
    const kw = searchTerm.trim().toLowerCase();
    const list = kw
      ? products.filter(
          (p) =>
            (p.model || "").toLowerCase().includes(kw) ||
            (p.manufacturer || "").toLowerCase().includes(kw) ||
            (p.specification || "").toLowerCase().includes(kw)
        )
      : [...products];

    if (sortMode === "price-asc") {
      list.sort((a, b) => Number(a.selling_price || 0) - Number(b.selling_price || 0));
    } else if (sortMode === "price-desc") {
      list.sort((a, b) => Number(b.selling_price || 0) - Number(a.selling_price || 0));
    } else if (sortMode === "stock-desc") {
      list.sort((a, b) => Number(b.total_amount || 0) - Number(a.total_amount || 0));
    }
    return list;
  }, [products, searchTerm, sortMode]);

  const getProductUnit = (category: number) => {
    switch (category) {
      case 1:
      case 2:
        return "片";
      case 3:
        return "桶";
      case 4:
        return "个";
      default:
        return "片";
    }
  };

  const getProductQuantity = (model: string) => {
    if (productQuantities[model]) return productQuantities[model];
    if (cartItems[model]) return cartItems[model];
    return 1;
  };

  const isInCart = (model: string) => (cartItems[model] || 0) > 0;

  const setProductQuantity = (model: string, quantity: number, maxStock?: number) => {
    let safe = Math.max(1, Math.min(9999, quantity));
    if (maxStock && maxStock > 0) {
      safe = Math.min(safe, maxStock);
    }
    setProductQuantities((prev) => ({ ...prev, [model]: safe }));
  };

  const handleCategoryChange = (category: string) => {
    setSelectedCategory(category);
    if (category === "胶" || category === "洁具" || category === "全部") {
      setSelectedSurface("全部");
    }
  };

  const switchToMall = () => {
    setActiveSection("mall");
    window.scrollTo({ top: 0, behavior: "smooth" });
  };

  const openUserCenter = () => {
    setActiveSection("user");
    window.scrollTo({ top: 0, behavior: "smooth" });
  };

  const scrollToCatalog = () => {
    const el = document.getElementById("catalog");
    if (el) el.scrollIntoView({ behavior: "smooth", block: "start" });
  };

  const addToCart = async (product: Product) => {
    if (!isLoggedIn()) {
      toast({
        title: "请先登录",
        description: "登录后即可加入购物车与领券下单",
        variant: "destructive"
      });
      setActiveSection("user");
      return;
    }

    const quantity = getProductQuantity(product.model);
    const inCart = isInCart(product.model);

    try {
      setAddingToCart(product.model);
      await cartApi.changeCart({ model: product.model, amount: quantity });
      setCartItems((prev) => ({ ...prev, [product.model]: quantity }));
      toast({
        title: inCart ? "购物车数量已更新" : "已加入购物车",
        description: `${product.model} × ${quantity} ${getProductUnit(product.category)}`
      });
      setProductQuantities((prev) => {
        const next = { ...prev };
        delete next[product.model];
        return next;
      });
    } catch (error) {
      toast({
        title: inCart ? "更新失败" : "加入购物车失败",
        description: error instanceof Error ? error.message : "请稍后重试",
        variant: "destructive"
      });
    } finally {
      setAddingToCart(null);
    }
  };

  return (
    <div className="min-h-screen bg-[#faf9f7] text-slate-900 flex flex-col">
      {/* 顶部吸顶导航栏 */}
      <header className="sticky top-0 z-50 h-16 bg-white/90 backdrop-blur-md border-b border-stone-200/80">
        <div className="max-w-7xl mx-auto h-full px-4 sm:px-6 flex items-center justify-between gap-4">
          {/* 品牌 Logo */}
          <button
            type="button"
            onClick={switchToMall}
            className="flex items-center gap-2.5 text-left shrink-0 group"
          >
            <img
              src="/favicon.ico"
              alt="陶选"
              className="w-9 h-9 rounded-xl object-cover shadow-sm ring-1 ring-black/5"
            />
            <div className="leading-tight">
              <div className="text-lg font-bold tracking-tight text-slate-900 group-hover:text-blue-600 transition-colors">
                陶选商城
              </div>
              <div className="text-[10px] font-medium tracking-widest text-slate-400 uppercase">
                TAOXUAN CERAMICS
              </div>
            </div>
          </button>

          {/* 常驻搜索栏（桌面端） */}
          {activeSection === "mall" && (
            <div className="hidden md:flex flex-1 max-w-md relative">
              <Search className="absolute left-3.5 top-1/2 -translate-y-1/2 h-4 w-4 text-slate-400 pointer-events-none" />
              <Input
                type="text"
                placeholder="搜索瓷砖型号、品牌厂商或规格（如 800x800）"
                value={searchTerm}
                onChange={(e) => setSearchTerm(e.target.value)}
                className="pl-10 pr-9 h-9 rounded-full bg-stone-100/80 border-stone-200/80 text-sm focus-visible:bg-white focus-visible:ring-blue-500/30"
              />
              {searchTerm && (
                <button
                  type="button"
                  onClick={() => setSearchTerm("")}
                  className="absolute right-3 top-1/2 -translate-y-1/2 text-slate-400 hover:text-slate-600"
                >
                  <X className="h-3.5 w-3.5" />
                </button>
              )}
            </div>
          )}

          {/* 右侧操作组 */}
          <div className="flex items-center gap-1.5 sm:gap-2 shrink-0">
            <Button
              variant="outline"
              size="sm"
              onClick={() => setCouponOpen(true)}
              className="h-9 rounded-full border-amber-200 bg-amber-50/80 text-amber-700 hover:bg-amber-100 hover:text-amber-800 gap-1.5 px-3"
            >
              <Ticket className="h-4 w-4" />
              <span className="hidden sm:inline font-medium">领券中心</span>
            </Button>

            <Button
              variant={activeSection === "user" ? "default" : "ghost"}
              size="sm"
              onClick={openUserCenter}
              className={`h-9 rounded-full gap-1.5 px-3 ${
                activeSection === "user"
                  ? "bg-slate-900 text-white hover:bg-slate-800"
                  : "text-slate-700 hover:bg-stone-100"
              }`}
            >
              <UserRound className="h-4 w-4" />
              <span className="hidden sm:inline font-medium">
                {isLoggedIn() ? "个人中心" : "登录"}
              </span>
            </Button>

            <CartDropdown
              onOrderClick={() => setCartDialogOpen(true)}
              cartItems={cartItems}
              onCartChange={fetchCartItems}
            />

            <Button
              variant="ghost"
              size="icon"
              className="h-9 w-9 rounded-full text-slate-500 hover:text-slate-900 hover:bg-stone-100"
              onClick={() => window.open("/admin/", "_blank")}
              title="管理后台"
            >
              <Settings className="h-4 w-4" />
            </Button>
          </div>
        </div>
      </header>

      {activeSection === "mall" ? (
        <main className="flex-1">
          {/* 紧凑质感 Hero 横幅 */}
          <section className="max-w-7xl mx-auto px-4 sm:px-6 pt-5 pb-4">
            <div className="hero-section relative rounded-2xl overflow-hidden h-[220px] sm:h-[260px] shadow-md ring-1 ring-black/5">
              {BACKGROUND_IMAGES.map((image, index) => (
                <div
                  key={image}
                  className={`absolute inset-0 bg-cover bg-center transition-opacity duration-1000 ${
                    index === currentBgImage ? "opacity-100" : "opacity-0"
                  }`}
                  style={{ backgroundImage: `url(${image})` }}
                />
              ))}
              <div className="absolute inset-0 bg-gradient-to-r from-slate-950/85 via-slate-900/65 to-slate-900/25" />

              <div className="relative z-10 h-full px-6 sm:px-10 flex flex-col justify-center max-w-2xl">
                <div className="inline-flex items-center gap-1.5 w-fit px-2.5 py-1 rounded-full bg-white/15 backdrop-blur-md text-amber-200 text-xs font-medium mb-3">
                  <Sparkles className="h-3.5 w-3.5" />
                  <span>原厂直供 · 多仓现货即时锁定</span>
                </div>
                <h1 className="text-2xl sm:text-4xl font-bold text-white tracking-tight leading-tight">
                  甄选原厂瓷砖，直发您的理想空间
                </h1>
                <p className="mt-2 text-xs sm:text-sm text-slate-200/90 max-w-lg leading-relaxed">
                  覆盖墙砖、地砖、大规格岩板与配套辅材，支持大促限时领券、透明库存与极速专车配送。
                </p>
                <div className="mt-4 flex items-center gap-2.5">
                  <Button
                    size="sm"
                    onClick={() => setCouponOpen(true)}
                    className="rounded-full bg-amber-500 hover:bg-amber-600 text-white px-4 h-9 font-medium shadow-sm"
                  >
                    <Ticket className="h-4 w-4 mr-1.5" />
                    限时领券
                  </Button>
                  <Button
                    size="sm"
                    variant="secondary"
                    onClick={scrollToCatalog}
                    className="rounded-full bg-white/90 hover:bg-white text-slate-900 px-4 h-9 font-medium"
                  >
                    浏览现货
                  </Button>
                </div>
              </div>

              {/* 右下角卖点提示 + 轮播点 */}
              <div className="hidden md:flex items-center gap-4 absolute right-6 top-5 z-10 text-xs text-white/85">
                <span className="inline-flex items-center gap-1">
                  <ShieldCheck className="h-3.5 w-3.5 text-emerald-400" /> 原厂质检
                </span>
                <span className="inline-flex items-center gap-1">
                  <PackageCheck className="h-3.5 w-3.5 text-sky-400" /> 实时库存
                </span>
                <span className="inline-flex items-center gap-1">
                  <Truck className="h-3.5 w-3.5 text-amber-400" /> 专车派送
                </span>
              </div>
              <div className="absolute bottom-3.5 right-6 flex items-center gap-1.5 z-10">
                {BACKGROUND_IMAGES.map((_, idx) => (
                  <button
                    key={idx}
                    type="button"
                    aria-label={`切换到第 ${idx + 1} 张`}
                    onClick={() => setCurrentBgImage(idx)}
                    className={`h-1.5 rounded-full transition-all ${
                      idx === currentBgImage ? "w-5 bg-white" : "w-1.5 bg-white/45 hover:bg-white/75"
                    }`}
                  />
                ))}
              </div>
            </div>
          </section>

          {/* 移动端搜索栏 */}
          <div className="md:hidden max-w-7xl mx-auto px-4 pb-3">
            <div className="relative">
              <Search className="absolute left-3.5 top-1/2 -translate-y-1/2 h-4 w-4 text-slate-400" />
              <Input
                type="text"
                placeholder="搜索型号、厂商或规格..."
                value={searchTerm}
                onChange={(e) => setSearchTerm(e.target.value)}
                className="pl-10 h-9 rounded-full bg-white border-stone-200 text-sm"
              />
            </div>
          </div>

          {/* 筛选 + 商品网格区 */}
          <section id="catalog" className="max-w-7xl mx-auto px-4 sm:px-6 pb-14">
            {/* 紧凑筛选工具栏 */}
            <div className="bg-white rounded-2xl border border-stone-200/80 p-4 mb-5 shadow-xs space-y-3">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="text-xs font-semibold text-slate-400 mr-1">分类</span>
                  {CATEGORIES.map((category) => (
                    <button
                      key={category}
                      type="button"
                      onClick={() => handleCategoryChange(category)}
                      className={`px-3.5 py-1.5 rounded-full text-xs sm:text-sm font-medium transition-all ${
                        selectedCategory === category
                          ? "bg-slate-900 text-white shadow-xs"
                          : "bg-stone-100 text-slate-600 hover:bg-stone-200/80 hover:text-slate-900"
                      }`}
                    >
                      {category}
                    </button>
                  ))}
                </div>

                <div className="flex items-center gap-2.5 ml-auto">
                  <span className="text-xs text-slate-400 tabular-nums">
                    共 <strong className="text-slate-700">{displayedProducts.length}</strong> 款
                  </span>
                  <div className="inline-flex items-center gap-1 rounded-full bg-stone-100 p-0.5 text-xs">
                    <ArrowUpDown className="h-3.5 w-3.5 text-slate-400 ml-2" />
                    <select
                      value={sortMode}
                      onChange={(e) => setSortMode(e.target.value as SortMode)}
                      className="bg-transparent text-slate-700 font-medium py-1 pr-2.5 pl-1 outline-none cursor-pointer"
                    >
                      <option value="default">综合排序</option>
                      <option value="price-asc">价格从低到高</option>
                      <option value="price-desc">价格从高到低</option>
                      <option value="stock-desc">库存优先</option>
                    </select>
                  </div>
                </div>
              </div>

              {(selectedCategory === "墙砖" || selectedCategory === "地砖") && (
                <div className="flex flex-wrap items-center gap-1.5 pt-2.5 border-t border-stone-100">
                  <span className="text-xs font-semibold text-slate-400 mr-1">工艺表面</span>
                  {SURFACE_TYPES.map((surface) => (
                    <button
                      key={surface}
                      type="button"
                      onClick={() => setSelectedSurface(surface)}
                      className={`px-3 py-1 rounded-full text-xs font-medium transition-all ${
                        selectedSurface === surface
                          ? "bg-blue-600 text-white"
                          : "bg-stone-50 text-slate-600 border border-stone-200/80 hover:bg-stone-100"
                      }`}
                    >
                      {surface}
                    </button>
                  ))}
                </div>
              )}
            </div>

            {/* 加载态 */}
            {loading && products.length === 0 ? (
              <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4 gap-5">
                {Array.from({ length: 8 }).map((_, i) => (
                  <div
                    key={i}
                    className="bg-white rounded-2xl border border-stone-200/80 overflow-hidden animate-pulse"
                  >
                    <div className="aspect-[4/3] bg-stone-200/70" />
                    <div className="p-4 space-y-3">
                      <div className="h-5 bg-stone-200/70 rounded w-2/3" />
                      <div className="h-4 bg-stone-100 rounded w-1/2" />
                      <div className="h-9 bg-stone-200/70 rounded-xl w-full" />
                    </div>
                  </div>
                ))}
              </div>
            ) : displayedProducts.length === 0 ? (
              <div className="bg-white rounded-2xl border border-stone-200/80 py-16 text-center">
                <p className="text-slate-500 text-sm">没有找到符合条件的商品，试试清空搜索或切换分类</p>
                {searchTerm && (
                  <Button
                    variant="outline"
                    size="sm"
                    className="mt-3 rounded-full"
                    onClick={() => setSearchTerm("")}
                  >
                    清空搜索词
                  </Button>
                )}
              </div>
            ) : (
              <>
                <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4 gap-5">
                  {displayedProducts.map((product, index) => {
                    const outOfStock = (product.total_amount || 0) <= 0;
                    const lowStock = !outOfStock && (product.total_amount || 0) <= 20;
                    const unit = getProductUnit(product.category);
                    const specText = product.category === 3 ? "" : product.specification;
                    const surfaceText =
                      product.category === 3 || product.category === 4
                        ? ""
                        : surfaceMap[product.surface] || "";

                    return (
                      <article
                        key={`${product.model}-${index}`}
                        className="group bg-white rounded-2xl border border-stone-200/80 overflow-hidden hover:shadow-lg hover:border-stone-300 transition-all duration-200 flex flex-col"
                      >
                        {/* 4:3 商品图 */}
                        <div className="relative aspect-[4/3] overflow-hidden bg-stone-100">
                          <img
                            src={product.picture || FALLBACK_IMG}
                            alt={product.model}
                            loading="lazy"
                            className="w-full h-full object-cover group-hover:scale-105 transition-transform duration-500"
                          />
                          <Badge className="absolute top-2.5 left-2.5 bg-slate-900/75 hover:bg-slate-900/85 text-white backdrop-blur-sm border-0 text-[11px] font-medium px-2 py-0.5">
                            {categoryMap[product.category] || "瓷砖"}
                          </Badge>
                          <Badge
                            className={`absolute top-2.5 right-2.5 border-0 text-[11px] font-medium px-2 py-0.5 backdrop-blur-sm ${
                              outOfStock
                                ? "bg-slate-600/85 text-white"
                                : lowStock
                                  ? "bg-amber-500/90 text-white"
                                  : "bg-emerald-600/85 text-white"
                            }`}
                          >
                            {outOfStock ? "已售罄" : `现货 ${product.total_amount} ${unit}`}
                          </Badge>
                        </div>

                        {/* 商品信息与加购 */}
                        <div className="p-4 flex-1 flex flex-col justify-between gap-3">
                          <div>
                            <div className="flex items-baseline justify-between gap-2">
                              <h3
                                className="font-bold text-slate-900 text-base truncate group-hover:text-blue-600 transition-colors"
                                title={product.model}
                              >
                                {product.model}
                              </h3>
                              <div className="shrink-0 text-right tabular-nums">
                                <span className="text-lg font-bold text-blue-600">
                                  ¥{product.selling_price}
                                </span>
                                <span className="text-[11px] text-slate-400 ml-0.5">/{unit}</span>
                              </div>
                            </div>

                            <div className="mt-2 flex flex-wrap gap-1.5">
                              {product.manufacturer && (
                                <span className="inline-flex items-center px-2 py-0.5 rounded-md bg-stone-100 text-slate-600 text-[11px]">
                                  {product.manufacturer}
                                </span>
                              )}
                              {specText && (
                                <span className="inline-flex items-center px-2 py-0.5 rounded-md bg-stone-100 text-slate-600 text-[11px]">
                                  {specText}
                                </span>
                              )}
                              {surfaceText && (
                                <span className="inline-flex items-center px-2 py-0.5 rounded-md bg-blue-50 text-blue-700 text-[11px]">
                                  {surfaceText}
                                </span>
                              )}
                            </div>
                          </div>

                          <div className="flex items-center gap-2 pt-2 border-t border-stone-100">
                            <div className="flex items-center rounded-lg border border-stone-200 bg-stone-50 h-8">
                              <button
                                type="button"
                                disabled={outOfStock}
                                onClick={() =>
                                  setProductQuantity(
                                    product.model,
                                    getProductQuantity(product.model) - 1,
                                    product.total_amount
                                  )
                                }
                                className="w-7 h-full flex items-center justify-center text-slate-500 hover:text-slate-900 disabled:opacity-40"
                              >
                                <Minus className="h-3 w-3" />
                              </button>
                              <input
                                type="number"
                                min={1}
                                max={product.total_amount || 9999}
                                disabled={outOfStock}
                                value={getProductQuantity(product.model)}
                                onChange={(e) =>
                                  setProductQuantity(
                                    product.model,
                                    parseInt(e.target.value, 10) || 1,
                                    product.total_amount
                                  )
                                }
                                className="w-10 text-center text-xs font-semibold bg-transparent outline-none tabular-nums"
                              />
                              <button
                                type="button"
                                disabled={outOfStock}
                                onClick={() =>
                                  setProductQuantity(
                                    product.model,
                                    getProductQuantity(product.model) + 1,
                                    product.total_amount
                                  )
                                }
                                className="w-7 h-full flex items-center justify-center text-slate-500 hover:text-slate-900 disabled:opacity-40"
                              >
                                <Plus className="h-3 w-3" />
                              </button>
                            </div>

                            <Button
                              size="sm"
                              disabled={outOfStock || addingToCart === product.model}
                              onClick={() => addToCart(product)}
                              className={`flex-1 h-8 rounded-lg text-xs font-medium ${
                                isInCart(product.model)
                                  ? "bg-slate-900 hover:bg-slate-800 text-white"
                                  : "bg-blue-600 hover:bg-blue-700 text-white"
                              }`}
                            >
                              {addingToCart === product.model ? (
                                <Loader2 className="h-3.5 w-3.5 animate-spin" />
                              ) : outOfStock ? (
                                "暂时缺货"
                              ) : (
                                <>
                                  <ShoppingCart className="h-3.5 w-3.5 mr-1.5" />
                                  {isInCart(product.model) ? "更新数量" : "加入购物车"}
                                </>
                              )}
                            </Button>
                          </div>
                        </div>
                      </article>
                    );
                  })}
                </div>

                {products.length < total && !loading && (
                  <div className="flex justify-center mt-8">
                    <Button
                      variant="outline"
                      onClick={() => setCurrentPage((p) => p + 1)}
                      className="rounded-full px-6 border-stone-300 text-slate-700 hover:bg-white"
                    >
                      加载更多商品（{products.length}/{total}）
                    </Button>
                  </div>
                )}
              </>
            )}
          </section>
        </main>
      ) : (
        <main className="flex-1 pt-4 pb-10">
          <UserDashboard onBack={switchToMall} />
        </main>
      )}

      {/* 极简一体化页脚 */}
      <footer id="contact" className="bg-white border-t border-stone-200/80 py-6 mt-auto">
        <div className="max-w-7xl mx-auto px-4 sm:px-6 flex flex-col sm:flex-row items-center justify-between gap-3 text-xs text-slate-500">
          <div className="flex flex-wrap items-center justify-center gap-4">
            <span className="inline-flex items-center gap-1.5">
              <Phone className="h-3.5 w-3.5 text-slate-400" />
              400-123-4567
            </span>
            <span className="inline-flex items-center gap-1.5">
              <MapPin className="h-3.5 w-3.5 text-slate-400" />
              线下陶瓷城直营仓
            </span>
          </div>
          <div className="flex flex-wrap items-center justify-center gap-4">
            <a
              href="https://beian.miit.gov.cn/"
              target="_blank"
              rel="noopener noreferrer"
              className="hover:text-slate-800 transition-colors"
            >
              蒙ICP备2025026241号
            </a>
            <a
              href="https://www.beian.gov.cn/portal/registerSystemInfo?recordcode=15042902150591"
              target="_blank"
              rel="noopener noreferrer"
              className="inline-flex items-center gap-1 hover:text-slate-800 transition-colors"
            >
              <img src="https://www.beian.gov.cn/img/ghs.png" alt="公安备案" className="h-3.5 w-3.5" />
              蒙公网安备15042902150591号
            </a>
          </div>
        </div>
      </footer>

      <PurchaseDialog
        isOpen={purchaseDialogOpen}
        onClose={() => setPurchaseDialogOpen(false)}
        product={selectedProduct}
      />

      <CartDialog isOpen={cartDialogOpen} onClose={() => setCartDialogOpen(false)} />

      <CouponCenter
        isOpen={couponOpen}
        onClose={() => setCouponOpen(false)}
        onLoginRequired={openUserCenter}
      />

      <AIAssistant />
      <Toaster />
    </div>
  );
};

export default Index;
