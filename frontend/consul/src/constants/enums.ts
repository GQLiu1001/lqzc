export interface EnumOption<T = number> {
  label: string;
  value: T;
  tagType?: 'primary' | 'success' | 'warning' | 'danger' | 'info';
}

export const WAREHOUSE_OPTIONS: EnumOption<number>[] = [
  { label: '1 号仓', value: 1 },
  { label: '2 号仓', value: 2 },
  { label: '3 号仓', value: 3 },
  { label: '4 号仓', value: 4 }
];

export const CATEGORY_OPTIONS: EnumOption<number>[] = [
  { label: '墙砖', value: 1, tagType: 'primary' },
  { label: '地砖', value: 2, tagType: 'success' },
  { label: '胶', value: 3, tagType: 'warning' },
  { label: '洁具', value: 4, tagType: 'info' }
];

export const SURFACE_OPTIONS: EnumOption<number>[] = [
  { label: '抛光', value: 1 },
  { label: '哑光', value: 2 },
  { label: '釉面', value: 3 },
  { label: '通体大理石', value: 4 },
  { label: '微晶石', value: 5 },
  { label: '岩板', value: 6 }
];

export const LOG_TYPE_OPTIONS: EnumOption<number>[] = [
  { label: '入库', value: 1, tagType: 'success' },
  { label: '出库', value: 2, tagType: 'warning' },
  { label: '调拨', value: 3, tagType: 'primary' },
  { label: '已冲正', value: 4, tagType: 'info' }
];

export const DISPATCH_STATUS_OPTIONS: EnumOption<number>[] = [
  { label: '待派送', value: 0, tagType: 'warning' },
  { label: '待接单', value: 1, tagType: 'primary' },
  { label: '派送中', value: 2, tagType: 'primary' },
  { label: '已完成', value: 3, tagType: 'success' }
];

export const ORDER_STATUS_OPTIONS: EnumOption<number>[] = [
  { label: '待支付', value: 0, tagType: 'warning' },
  { label: '待派送', value: 1, tagType: 'primary' },
  { label: '派送中', value: 2, tagType: 'primary' },
  { label: '已完成', value: 3, tagType: 'success' },
  { label: '已取消', value: 4, tagType: 'info' }
];

export const SELECTION_STATUS_OPTIONS: EnumOption<number>[] = [
  { label: '待跟进', value: 0, tagType: 'warning' },
  { label: '已联系', value: 1, tagType: 'primary' },
  { label: '已转单', value: 2, tagType: 'success' },
  { label: '已作废', value: 3, tagType: 'info' }
];

export const DRIVER_AUDIT_OPTIONS: EnumOption<number>[] = [
  { label: '待审核', value: 0, tagType: 'warning' },
  { label: '已通过', value: 1, tagType: 'success' },
  { label: '已拒绝', value: 2, tagType: 'danger' }
];

export const COUPON_TYPE_OPTIONS: EnumOption<number>[] = [
  { label: '满减券', value: 1, tagType: 'primary' },
  { label: '折扣券', value: 2, tagType: 'success' },
  { label: '无门槛券', value: 3, tagType: 'warning' }
];

export function findOption<T>(options: EnumOption<T>[], value: T | undefined | null): EnumOption<T> | undefined {
  return options.find((opt) => opt.value === value);
}

export function getOptionLabel<T>(options: EnumOption<T>[], value: T | undefined | null, fallback = '-'): string {
  return findOption(options, value)?.label ?? fallback;
}

export function getOptionTagType<T>(
  options: EnumOption<T>[],
  value: T | undefined | null
): 'primary' | 'success' | 'warning' | 'danger' | 'info' {
  return findOption(options, value)?.tagType ?? 'info';
}

export function getUnitLabel(category: number | undefined | null): string {
  return category === 1 || category === 2 ? '片' : '个';
}

export function formatMoney(val: number | string | undefined | null): string {
  const num = Number(val ?? 0);
  return `¥${Number.isNaN(num) ? '0.00' : num.toFixed(2)}`;
}

/** 统一格式化时间为 YYYY-MM-DD HH:mm */
export function formatDateTime(val: string | undefined | null): string {
  if (!val) return '-';
  const normalized = String(val).replace('T', ' ').trim();
  return normalized.length >= 16 ? normalized.slice(0, 16) : normalized;
}
