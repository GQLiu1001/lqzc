<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import { ArrowDown, Delete, Plus, Refresh, Search, Van } from '@element-plus/icons-vue';
import PageShell from '@/components/common/PageShell.vue';
import ProductSelect from '@/components/common/ProductSelect.vue';
import {
  confirmReceive,
  deleteOrder,
  dispatchOrder,
  getOrderDetail,
  getOrders,
  postOrder,
  updateDispatchStatus,
  updateOrder
} from '@/api/order';
import type { InventoryItem, OrderItem, OrderListItem, SubOrderItem } from '@/types/interfaces';
import {
  DISPATCH_STATUS_OPTIONS,
  formatDateTime,
  formatMoney,
  getOptionLabel,
  getOptionTagType,
  getUnitLabel
} from '@/constants/enums';
import { getAdminCustomerList, getCustomerAddresses, type CustomerAddress } from '@/api/customer';
import { useInventoryCatalogStore } from '@/stores/inventoryCatalog';

interface DraftOrderLine {
  item_id: number | undefined;
  model: string;
  specification: string;
  unitPrice: number;
  availableStock: number;
  category: number;
  amount: number;
  subtotal_price: number;
}

const router = useRouter();
const catalog = useInventoryCatalogStore();

const loading = ref(false);
const rows = ref<OrderListItem[]>([]);
const total = ref(0);
const dateRange = ref<[string, string] | null>(null);
const query = reactive({
  current: 1,
  size: 12,
  customer_phone: '',
  dispatch_status: undefined as number | undefined
});

const filteredRows = computed(() => {
  if (query.dispatch_status == null) return rows.value;
  return rows.value.filter((r) => r.dispatch_status === query.dispatch_status);
});

const fetchList = async () => {
  loading.value = true;
  try {
    const params: Record<string, any> = {
      current: query.current,
      size: query.size
    };
    if (query.customer_phone.trim()) {
      params.customerPhone = query.customer_phone.trim();
    }
    if (dateRange.value?.length === 2) {
      params.startTime = dateRange.value[0];
      params.endTime = dateRange.value[1];
    }
    const res: any = await getOrders(params);
    const body = res.data;
    if (body?.code === 200 && body.data) {
      rows.value = body.data.records || [];
      total.value = body.data.total || 0;
    } else {
      rows.value = [];
      total.value = 0;
    }
  } catch (err) {
    console.error('加载订单失败:', err);
    ElMessage.error('加载订单列表失败');
  } finally {
    loading.value = false;
  }
};

const handleSearch = () => {
  query.current = 1;
  fetchList();
};

const handleReset = () => {
  query.customer_phone = '';
  query.dispatch_status = undefined;
  dateRange.value = null;
  query.current = 1;
  fetchList();
};

// 订单详情抽屉
const detailDrawer = ref(false);
const detailLoading = ref(false);
const currentOrder = ref<OrderListItem | null>(null);
const subOrders = ref<SubOrderItem[]>([]);
const editRemark = ref('');
const editPhone = ref('');

const openDetail = async (row: OrderListItem) => {
  currentOrder.value = row;
  editPhone.value = row.customer_phone || '';
  editRemark.value = row.remark || '';
  detailDrawer.value = true;
  detailLoading.value = true;
  catalog.ensureLoaded();
  try {
    const res: any = await getOrderDetail(row.id);
    const body = res.data;
    if (body?.code === 200 && body.data) {
      subOrders.value = body.data.sub_order || body.data.records || [];
    } else {
      subOrders.value = [];
    }
  } catch {
    subOrders.value = [];
  } finally {
    detailLoading.value = false;
  }
};

const getSubItemModel = (sub: SubOrderItem) => {
  if (sub.model_number) return sub.model_number;
  const cached = catalog.getById(sub.item_id);
  return cached ? cached.model : `商品 #${sub.item_id}`;
};

const getSubItemSpec = (sub: SubOrderItem) => {
  if (sub.specification) return sub.specification;
  const cached = catalog.getById(sub.item_id);
  if (!cached) return '-';
  return [cached.specification, cached.warehouse_num ? `${cached.warehouse_num}号仓` : '']
    .filter(Boolean)
    .join(' · ');
};

const saveOrderMeta = async () => {
  if (!currentOrder.value) return;
  try {
    const res: any = await updateOrder({
      id: currentOrder.value.id,
      customer_phone: editPhone.value,
      remark: editRemark.value
    });
    if (res.data?.code === 200) {
      ElMessage.success('订单信息已更新');
      fetchList();
    } else {
      ElMessage.error(res.data?.message || '更新失败');
    }
  } catch {
    ElMessage.error('更新订单失败');
  }
};

// 客户下拉选项（新建订单用）
const customerOptions = ref<{ id: number; nickname: string; phone: string; level?: number }[]>([]);
const customerLoading = ref(false);
const customerKeyword = ref('');

const filteredCustomerOptions = computed(() => {
  const kw = customerKeyword.value.trim().toLowerCase();
  if (!kw) return customerOptions.value;
  return customerOptions.value.filter(
    (c) => c.nickname?.toLowerCase().includes(kw) || c.phone?.includes(kw)
  );
});

const loadCustomerOptions = async () => {
  if (customerOptions.value.length > 0 || customerLoading.value) return;
  customerLoading.value = true;
  try {
    const res: any = await getAdminCustomerList({ current: 1, size: 200 });
    if (res.data?.code === 200 && res.data?.data?.records) {
      customerOptions.value = res.data.data.records;
    }
  } catch (err) {
    console.error('加载客户列表失败:', err);
  } finally {
    customerLoading.value = false;
  }
};

// 新建订单抽屉
const createDrawer = ref(false);
const createSubmitting = ref(false);
const emptyLine = (): DraftOrderLine => ({
  item_id: undefined,
  model: '',
  specification: '',
  unitPrice: 0,
  availableStock: 0,
  category: 1,
  amount: 1,
  subtotal_price: 0
});

const createForm = reactive({
  customer_phone: '',
  remark: '',
  items: [emptyLine()] as DraftOrderLine[]
});

const createTotalPrice = computed(() =>
  createForm.items.reduce((sum, it) => sum + Number(it.subtotal_price || 0), 0)
);

const hasStockOverflow = computed(() =>
  createForm.items.some((it) => it.item_id && it.amount > it.availableStock)
);

const openCreate = () => {
  catalog.ensureLoaded(true);
  loadCustomerOptions();
  customerKeyword.value = '';
  createForm.customer_phone = '';
  createForm.remark = '';
  createForm.items = [emptyLine()];
  createDrawer.value = true;
};

const addCreateItem = () => {
  createForm.items.push(emptyLine());
};

const removeCreateItem = (idx: number) => {
  if (createForm.items.length > 1) {
    createForm.items.splice(idx, 1);
  }
};

const handleProductSelect = (line: DraftOrderLine, item: InventoryItem | undefined) => {
  if (!item) {
    Object.assign(line, emptyLine());
    return;
  }
  line.item_id = item.id;
  line.model = item.model;
  line.specification = item.specification || '';
  line.unitPrice = Number(item.selling_price || 0);
  line.availableStock = Number(item.total_amount || 0);
  line.category = item.category || 1;
  line.amount = Math.min(Math.max(1, line.amount || 1), Math.max(1, line.availableStock));
  line.subtotal_price = Number((line.unitPrice * line.amount).toFixed(2));
};

const handleAmountChange = (line: DraftOrderLine) => {
  line.subtotal_price = Number((line.unitPrice * (line.amount || 0)).toFixed(2));
};

const submitCreate = async () => {
  const phone = createForm.customer_phone.trim();
  if (!/^1[3-9]\d{9}$/.test(phone)) {
    ElMessage.warning('请输入有效的 11 位客户手机号');
    return;
  }
  const selected = createForm.items.filter((it) => it.item_id && it.amount > 0);
  if (selected.length === 0) {
    ElMessage.warning('请至少选择一件商品');
    return;
  }
  if (hasStockOverflow.value) {
    ElMessage.error('部分商品下单数量超过当前可用库存，请调整后再提交');
    return;
  }

  const payloadItems: OrderItem[] = selected.map((it) => ({
    item_id: it.item_id!,
    model: it.model,
    amount: it.amount,
    subtotal_price: it.subtotal_price
  }));

  createSubmitting.value = true;
  try {
    const res: any = await postOrder({
      customer_phone: phone,
      total_price: Number(createTotalPrice.value.toFixed(2)),
      items: payloadItems,
      remark: createForm.remark
    });
    if (res.data?.code === 200) {
      ElMessage.success('订单创建成功');
      createDrawer.value = false;
      fetchList();
      catalog.ensureLoaded(true);
    } else {
      ElMessage.error(res.data?.message || '创建失败');
    }
  } catch {
    ElMessage.error('创建订单失败');
  } finally {
    createSubmitting.value = false;
  }
};

// 派送弹窗
const dispatchDialog = ref(false);
const dispatchSubmitting = ref(false);
const dispatchAddrLoading = ref(false);
const dispatchAddresses = ref<{ label: string; value: string; receiver: string; isDefault: boolean }[]>([]);
const dispatchForm = reactive({
  id: 0,
  order_no: '',
  customer_phone: '',
  delivery_address: '',
  delivery_fee: 50,
  goods_weight: 100,
  remark: ''
});

const openDispatch = async (row: OrderListItem) => {
  Object.assign(dispatchForm, {
    id: row.id,
    order_no: row.order_no,
    customer_phone: row.customer_phone,
    delivery_address: (row as any).delivery_address || '',
    delivery_fee: 50,
    goods_weight: 100,
    remark: row.remark || ''
  });
  dispatchAddresses.value = [];
  dispatchDialog.value = true;

  if (!row.customer_phone) return;
  dispatchAddrLoading.value = true;
  try {
    const res: any = await getCustomerAddresses(row.customer_phone);
    const list: CustomerAddress[] = res.data?.data || [];
    dispatchAddresses.value = list.map((a) => {
      const fullAddr = `${a.province || ''}${a.city || ''}${a.district || ''} ${a.detail || ''}`.trim();
      return {
        label: fullAddr,
        value: fullAddr,
        receiver: `${a.receiver_name || ''} ${a.receiver_phone || ''}`.trim(),
        isDefault: a.is_default === 1
      };
    });
    if (!dispatchForm.delivery_address && dispatchAddresses.value.length > 0) {
      const preferred =
        dispatchAddresses.value.find((a) => a.isDefault) || dispatchAddresses.value[0];
      dispatchForm.delivery_address = preferred.value;
    }
  } catch (err) {
    console.error('拉取客户收货地址失败:', err);
  } finally {
    dispatchAddrLoading.value = false;
  }
};

const submitDispatch = async () => {
  if (!dispatchForm.delivery_address.trim()) {
    ElMessage.warning('请填写收货地址');
    return;
  }
  dispatchSubmitting.value = true;
  try {
    const res: any = await dispatchOrder({ ...dispatchForm });
    if (res.data?.code === 200) {
      ElMessage.success('已发起派送');
      dispatchDialog.value = false;
      fetchList();
    } else {
      ElMessage.error(res.data?.message || '派送失败');
    }
  } catch {
    ElMessage.error('派送请求失败');
  } finally {
    dispatchSubmitting.value = false;
  }
};

const handleConfirmReceive = (row: OrderListItem) => {
  ElMessageBox.confirm(`确认订单 ${row.order_no} 已签收并自动发放积分吗？`, '确认收货', {
    type: 'info',
    confirmButtonText: '确认收货',
    cancelButtonText: '取消'
  })
    .then(async () => {
      const res: any = await confirmReceive(row.id);
      if (res.data?.code === 200) {
        ElMessage.success('已确认收货');
        fetchList();
      } else {
        ElMessage.error(res.data?.message || '操作失败');
      }
    })
    .catch(() => {});
};

const handleRollbackDispatch = async (row: OrderListItem) => {
  const res: any = await updateDispatchStatus(row.id, 0);
  if (res.data?.code === 200) {
    ElMessage.success('已退回待派送');
    fetchList();
  } else {
    ElMessage.error(res.data?.message || '操作失败');
  }
};

const handleMoreCommand = (cmd: string, row: OrderListItem) => {
  if (cmd === 'aftersales') {
    router.push(`/dashboard/order/aftersales/${row.id}`);
  } else if (cmd === 'rollback') {
    handleRollbackDispatch(row);
  } else if (cmd === 'delete') {
    handleDelete(row);
  }
};

const handleDelete = (row: OrderListItem) => {
  ElMessageBox.confirm(`确定删除订单 ${row.order_no} 吗？`, '删除确认', {
    type: 'warning',
    confirmButtonText: '删除',
    cancelButtonText: '取消'
  })
    .then(async () => {
      const res: any = await deleteOrder(row.id);
      if (res.data?.code === 200) {
        ElMessage.success('订单已删除');
        fetchList();
      } else {
        ElMessage.error(res.data?.message || '删除失败');
      }
    })
    .catch(() => {});
};

onMounted(() => {
  catalog.ensureLoaded();
  fetchList();
});
</script>

<template>
  <PageShell title="订单中心" subtitle="统一管理门店与商城订单、商品模糊检索开单及派送调度">
    <template #actions>
      <el-button type="primary" @click="openCreate">
        <el-icon><Plus /></el-icon>
        <span>新建订单</span>
      </el-button>
    </template>

    <template #filters>
      <div class="filter-group">
        <el-input
          v-model="query.customer_phone"
          placeholder="客户手机号"
          clearable
          style="width: 180px"
          @keyup.enter="handleSearch"
        >
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>
        <el-select v-model="query.dispatch_status" placeholder="全部派送状态" clearable style="width: 130px">
          <el-option v-for="o in DISPATCH_STATUS_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
        </el-select>
        <el-date-picker
          v-model="dateRange"
          type="daterange"
          value-format="YYYY-MM-DD"
          range-separator="至"
          start-placeholder="开始日期"
          end-placeholder="结束日期"
          style="width: 245px"
          @change="handleSearch"
        />
      </div>
      <div class="filter-group">
        <el-button type="primary" plain @click="handleSearch">查询</el-button>
        <el-button @click="handleReset">
          <el-icon><Refresh /></el-icon>
          <span>重置</span>
        </el-button>
      </div>
    </template>

    <el-table :data="filteredRows" v-loading="loading" height="100%" stripe style="width: 100%">
      <el-table-column prop="order_no" label="订单号" min-width="180" show-overflow-tooltip>
        <template #default="{ row }">
          <span class="mono">{{ row.order_no }}</span>
        </template>
      </el-table-column>
      <el-table-column prop="customer_phone" label="客户电话" width="130" />
      <el-table-column label="订单金额" width="110" align="right">
        <template #default="{ row }">
          <span class="money">{{ formatMoney(row.total_price) }}</span>
        </template>
      </el-table-column>
      <el-table-column prop="sub_order_count" label="商品项" width="76" align="center" />
      <el-table-column label="派送状态" width="96" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="getOptionTagType(DISPATCH_STATUS_OPTIONS, row.dispatch_status)">
            {{ getOptionLabel(DISPATCH_STATUS_OPTIONS, row.dispatch_status) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="remark" label="备注" min-width="140" show-overflow-tooltip />
      <el-table-column label="下单时间" width="146">
        <template #default="{ row }">{{ formatDateTime(row.create_time) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="186" fixed="right" align="right">
        <template #default="{ row }">
          <div class="action-cell">
            <el-button link type="primary" size="small" @click="openDetail(row)">详情</el-button>
            <el-button
              v-if="row.dispatch_status === 0"
              link
              type="primary"
              size="small"
              @click="openDispatch(row)"
            >
              发起派送
            </el-button>
            <el-button
              v-else-if="row.dispatch_status === 1 || row.dispatch_status === 2"
              link
              type="success"
              size="small"
              @click="handleConfirmReceive(row)"
            >
              确认收货
            </el-button>
            <el-button
              v-else
              link
              type="warning"
              size="small"
              @click="router.push(`/dashboard/order/aftersales/${row.id}`)"
            >
              售后
            </el-button>

            <el-dropdown trigger="click" @command="(cmd: string) => handleMoreCommand(cmd, row)">
              <el-button link size="small" class="more-btn">
                更多<el-icon style="margin-left: 2px"><ArrowDown /></el-icon>
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item v-if="row.dispatch_status !== 3" command="aftersales">
                    订单售后
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-if="row.dispatch_status === 1 || row.dispatch_status === 2"
                    command="rollback"
                  >
                    退回待派送
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-if="row.dispatch_status === 0 || row.dispatch_status === 3"
                    command="delete"
                    divided
                  >
                    <span style="color: var(--danger)">删除订单</span>
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
        </template>
      </el-table-column>
    </el-table>

    <template #footer>
      <el-pagination
        v-model:current-page="query.current"
        v-model:page-size="query.size"
        :total="total"
        :page-sizes="[12, 20, 50]"
        layout="total, sizes, prev, pager, next"
        background
        small
        @size-change="fetchList"
        @current-change="fetchList"
      />
    </template>
  </PageShell>

  <!-- 订单详情抽屉 -->
  <el-drawer v-model="detailDrawer" :title="`订单详情 · ${currentOrder?.order_no || ''}`" size="560px">
    <div v-if="currentOrder" class="drawer-body">
      <div class="meta-box">
        <el-form label-position="top">
          <div class="pair-grid">
            <el-form-item label="客户电话">
              <el-input v-model="editPhone" />
            </el-form-item>
            <el-form-item label="订单总额">
              <el-input :model-value="formatMoney(currentOrder.total_price)" disabled />
            </el-form-item>
          </div>
          <el-form-item label="订单备注">
            <el-input v-model="editRemark" type="textarea" :rows="2" />
          </el-form-item>
          <div class="meta-actions">
            <el-button type="primary" size="small" @click="saveOrderMeta">保存基本信息</el-button>
            <el-button
              size="small"
              @click="router.push(`/dashboard/order/aftersales/${currentOrder.id}`)"
            >
              进入订单售后
            </el-button>
          </div>
        </el-form>
      </div>

      <h3 class="sub-heading">商品明细（{{ subOrders.length }} 项）</h3>
      <el-table :data="subOrders" v-loading="detailLoading" size="small" border style="width: 100%">
        <el-table-column label="商品型号 / 规格" min-width="180">
          <template #default="{ row }">
            <div class="item-model">{{ getSubItemModel(row) }}</div>
            <div class="item-spec">{{ getSubItemSpec(row) }}</div>
          </template>
        </el-table-column>
        <el-table-column prop="amount" label="数量" width="76" align="center" />
        <el-table-column label="小计" width="100" align="right">
          <template #default="{ row }">
            <span class="money">{{ formatMoney(row.subtotal_price) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" width="136">
          <template #default="{ row }">{{ formatDateTime(row.create_time) }}</template>
        </el-table-column>
      </el-table>
    </div>
  </el-drawer>

  <!-- 新建订单抽屉 -->
  <el-drawer v-model="createDrawer" title="新建线下订单" size="600px">
    <el-form label-position="top">
      <el-form-item label="选择客户（支持搜索昵称 / 手机号，也可直接输入新手机号）" required>
        <el-select
          v-model="createForm.customer_phone"
          filterable
          allow-create
          default-first-option
          clearable
          :loading="customerLoading"
          :filter-method="(val: string) => { customerKeyword = val; }"
          placeholder="选择系统内客户或输入 11 位手机号"
          style="width: 100%"
          @visible-change="(open: boolean) => { if (!open) customerKeyword = ''; }"
        >
          <el-option
            v-for="c in filteredCustomerOptions"
            :key="c.id"
            :label="`${c.nickname || '未命名'} · ${c.phone}`"
            :value="c.phone"
          >
            <div class="customer-opt">
              <span class="customer-opt-name">{{ c.nickname || '未命名客户' }}</span>
              <span class="customer-opt-phone">{{ c.phone }}</span>
            </div>
          </el-option>
        </el-select>
      </el-form-item>

      <div class="items-head">
        <span>选择商品（支持按型号 / 厂商 / 规格模糊搜索）</span>
        <el-button link type="primary" size="small" @click="addCreateItem">+ 添加一行</el-button>
      </div>

      <div class="draft-list">
        <div v-for="(line, idx) in createForm.items" :key="idx" class="draft-card">
          <div class="draft-top">
            <ProductSelect
              v-model="line.item_id"
              :only-in-stock="true"
              placeholder="输入型号 / 厂商模糊搜索商品"
              @select="(item) => handleProductSelect(line, item)"
            />
            <el-button
              link
              type="danger"
              :disabled="createForm.items.length === 1"
              @click="removeCreateItem(idx)"
            >
              <el-icon><Delete /></el-icon>
            </el-button>
          </div>

          <div v-if="line.item_id" class="draft-bottom">
            <div class="draft-info">
              <span>单价 <strong>{{ formatMoney(line.unitPrice) }}</strong></span>
              <span :class="{ 'stock-err': line.amount > line.availableStock }">
                可用库存 <strong>{{ line.availableStock }}</strong> {{ getUnitLabel(line.category) }}
              </span>
            </div>
            <div class="draft-controls">
              <span class="ctrl-label">数量</span>
              <el-input-number
                v-model="line.amount"
                :min="1"
                :max="Math.max(1, line.availableStock)"
                size="small"
                controls-position="right"
                style="width: 96px"
                @change="handleAmountChange(line)"
              />
              <span class="ctrl-label">小计</span>
              <el-input-number
                v-model="line.subtotal_price"
                :min="0"
                :precision="2"
                size="small"
                controls-position="right"
                style="width: 112px"
              />
            </div>
          </div>
        </div>
      </div>

      <div class="total-bar">
        <span>已选 {{ createForm.items.filter((i) => i.item_id).length }} 项商品</span>
        <span>合计应付：<strong>{{ formatMoney(createTotalPrice) }}</strong></span>
      </div>

      <el-form-item label="订单备注">
        <el-input v-model="createForm.remark" type="textarea" :rows="2" placeholder="可选：送货时间、楼层说明等" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="createDrawer = false">取消</el-button>
      <el-button type="primary" :loading="createSubmitting" :disabled="hasStockOverflow" @click="submitCreate">
        确认下单
      </el-button>
    </template>
  </el-drawer>

  <!-- 派送弹窗 -->
  <el-dialog v-model="dispatchDialog" title="发起司机派送" width="440px" align-center>
    <el-form label-position="top" :model="dispatchForm">
      <el-form-item label="收货地址（可选择客户已存地址，或直接输入新地址）" required>
        <el-select
          v-model="dispatchForm.delivery_address"
          filterable
          allow-create
          default-first-option
          clearable
          :loading="dispatchAddrLoading"
          placeholder="选择客户收货地址或手动输入"
          style="width: 100%"
        >
          <el-option
            v-for="addr in dispatchAddresses"
            :key="addr.value"
            :label="addr.label"
            :value="addr.value"
          >
            <div class="addr-opt">
              <span class="addr-opt-text">{{ addr.label }}</span>
              <span class="addr-opt-meta">
                {{ addr.receiver }}
                <el-tag v-if="addr.isDefault" size="small" type="primary" effect="plain">默认</el-tag>
              </span>
            </div>
          </el-option>
        </el-select>
      </el-form-item>
      <div class="pair-grid">
        <el-form-item label="配送费（元）">
          <el-input-number v-model="dispatchForm.delivery_fee" :min="0" :precision="2" style="width: 100%" />
        </el-form-item>
        <el-form-item label="货重（kg）">
          <el-input-number v-model="dispatchForm.goods_weight" :min="0" style="width: 100%" />
        </el-form-item>
      </div>
      <el-form-item label="派送备注">
        <el-input v-model="dispatchForm.remark" type="textarea" :rows="2" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="dispatchDialog = false">取消</el-button>
      <el-button type="primary" :loading="dispatchSubmitting" @click="submitDispatch">
        <el-icon><Van /></el-icon>
        <span>确认派送</span>
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.filter-group {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.action-cell {
  display: inline-flex;
  align-items: center;
  justify-content: flex-end;
  gap: 4px;
}

.more-btn {
  color: var(--text-muted);
}

.customer-opt {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
}

.customer-opt-name {
  font-weight: 600;
  color: var(--text-primary);
}

.customer-opt-phone {
  font-size: 12.5px;
  color: var(--text-muted);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}

.addr-opt {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  width: 100%;
}

.addr-opt-text {
  font-weight: 500;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
}

.addr-opt-meta {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--text-muted);
  flex-shrink: 0;
}

.mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-primary);
}

.money {
  font-weight: 600;
  color: var(--brand-primary);
}

.drawer-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.meta-box {
  padding: 14px;
  border-radius: 10px;
  background: var(--bg-canvas);
  border: 1px solid var(--border-subtle);
}

.meta-actions {
  display: flex;
  gap: 8px;
}

.sub-heading {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
}

.item-model {
  font-weight: 600;
  color: var(--text-primary);
  line-height: 1.3;
}

.item-spec {
  font-size: 11.5px;
  color: var(--text-muted);
}

.pair-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}

.items-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13px;
  font-weight: 600;
  color: var(--text-secondary);
  margin-bottom: 10px;
}

.draft-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.draft-card {
  padding: 12px;
  border-radius: 10px;
  background: var(--bg-canvas);
  border: 1px solid var(--border-color);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.draft-top {
  display: flex;
  align-items: center;
  gap: 8px;
}

.draft-bottom {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  padding-top: 8px;
  border-top: 1px dashed var(--border-color);
}

.draft-info {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 12.5px;
  color: var(--text-secondary);
}

.stock-err {
  color: var(--danger);
}

.draft-controls {
  display: flex;
  align-items: center;
  gap: 6px;
}

.ctrl-label {
  font-size: 12px;
  color: var(--text-muted);
}

.total-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13.5px;
  color: var(--text-secondary);
  margin: 14px 0;
  padding: 10px 14px;
  border-radius: 10px;
  background: var(--brand-primary-soft);
}

.total-bar strong {
  color: var(--brand-primary);
  font-size: 18px;
}
</style>
