<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { Refresh, Search } from '@element-plus/icons-vue';
import PageShell from '@/components/common/PageShell.vue';
import {
  deleteSelectionList,
  dispatchSelectionOrder,
  getSelectionListDetail,
  getSelectionLists,
  updateSelectionStatus
} from '@/api/selection';
import { getAvailableOrders } from '@/api/delivery';
import { updateDispatchStatus } from '@/api/order';
import {
  approveDriver,
  deleteDriver,
  getAllDrivers,
  rejectDriver,
  resetDriverMoney
} from '@/api/driver';
import type {
  DispatchOrderItem,
  Driver,
  SelectionItemRecord,
  SelectionListItem
} from '@/types/interfaces';
import {
  DISPATCH_STATUS_OPTIONS,
  DRIVER_AUDIT_OPTIONS,
  SELECTION_STATUS_OPTIONS,
  formatDateTime,
  formatMoney,
  getOptionLabel,
  getOptionTagType
} from '@/constants/enums';
import { useUserStore } from '@/stores/user';
import { useInventoryCatalogStore } from '@/stores/inventoryCatalog';

const userStore = useUserStore();
const catalog = useInventoryCatalogStore();
const activeTab = ref<'selection' | 'delivery' | 'driver'>('selection');
const keyword = ref('');
const statusFilter = ref<number | undefined>(undefined);

const tabOptions = [
  { label: '选品单管理', value: 'selection' },
  { label: '派送监控', value: 'delivery' },
  { label: '司机审核', value: 'driver' }
];

const loading = ref(false);
const pagination = reactive({ current: 1, size: 12, total: 0 });

const selectionRows = ref<SelectionListItem[]>([]);
const deliveryRows = ref<DispatchOrderItem[]>([]);
const driverRows = ref<Driver[]>([]);

const filteredSelections = computed(() => {
  const kw = keyword.value.trim().toLowerCase();
  return selectionRows.value.filter((r) => {
    const matchStatus = statusFilter.value == null || r.status === statusFilter.value;
    const matchKw =
      !kw ||
      r.selection_no?.toLowerCase().includes(kw) ||
      r.customer_phone?.includes(kw) ||
      r.delivery_address?.toLowerCase().includes(kw);
    return matchStatus && matchKw;
  });
});

const filteredDeliveries = computed(() => {
  const kw = keyword.value.trim().toLowerCase();
  return deliveryRows.value.filter((r) => {
    const matchKw =
      !kw ||
      r.order_no?.toLowerCase().includes(kw) ||
      r.customer_phone?.includes(kw) ||
      r.delivery_address?.toLowerCase().includes(kw);
    return matchKw;
  });
});

const filteredDrivers = computed(() => {
  const kw = keyword.value.trim().toLowerCase();
  return driverRows.value.filter((r) => {
    const matchStatus = statusFilter.value == null || r.audit_status === statusFilter.value;
    const matchKw = !kw || r.name?.toLowerCase().includes(kw) || r.phone?.includes(kw);
    return matchStatus && matchKw;
  });
});

const currentStatusOptions = computed(() => {
  if (activeTab.value === 'selection') return SELECTION_STATUS_OPTIONS;
  if (activeTab.value === 'delivery') return DISPATCH_STATUS_OPTIONS;
  return DRIVER_AUDIT_OPTIONS;
});

const selectionDetailDrawer = ref(false);
const selectionItems = ref<SelectionItemRecord[]>([]);

const loadData = async () => {
  loading.value = true;
  try {
    if (activeTab.value === 'selection') {
      const res: any = await getSelectionLists({
        current: pagination.current,
        size: pagination.size
      });
      const body = res.data;
      selectionRows.value = body?.data?.records || [];
      pagination.total = body?.data?.total || 0;
    } else if (activeTab.value === 'delivery') {
      const targetStatus = statusFilter.value ?? 1;
      const res: any = await getAvailableOrders(targetStatus, pagination.current, pagination.size);
      const body = res.data;
      const rawRecords: DispatchOrderItem[] = body?.data?.records || [];
      deliveryRows.value = rawRecords.map((r) => ({
        ...r,
        dispatch_status: r.dispatch_status ?? targetStatus
      }));
      pagination.total = body?.data?.total || 0;
    } else {
      const res: any = await getAllDrivers({
        current: pagination.current,
        size: pagination.size
      });
      const body = res.data;
      driverRows.value = body?.data?.records || body?.data?.drivers || [];
      pagination.total = body?.data?.total || driverRows.value.length;
    }
  } catch (err) {
    console.error('加载履约数据失败:', err);
    ElMessage.error('加载数据失败');
  } finally {
    loading.value = false;
  }
};

const handleTabChange = () => {
  keyword.value = '';
  statusFilter.value = activeTab.value === 'delivery' ? 1 : undefined;
  pagination.current = 1;
  loadData();
};

const handleStatusFilterChange = () => {
  if (activeTab.value === 'delivery') {
    pagination.current = 1;
    loadData();
  }
};

const openSelectionDetail = async (row: SelectionListItem) => {
  selectionDetailDrawer.value = true;
  catalog.ensureLoaded();
  try {
    const res: any = await getSelectionListDetail(row.id);
    selectionItems.value = res.data?.data || [];
  } catch {
    selectionItems.value = [];
  }
};

const handleMarkContacted = async (row: SelectionListItem) => {
  const res: any = await updateSelectionStatus(row.id, 1);
  if (res.data?.code === 200) {
    ElMessage.success('已标记为已联系');
    loadData();
  }
};

const handleConvertSelection = (row: SelectionListItem) => {
  ElMessageBox.confirm(`确认将选品单 #${row.id} 转为正式订单并派发吗？`, '转单确认', {
    type: 'info'
  })
    .then(async () => {
      const res: any = await dispatchSelectionOrder(row.id);
      if (res.data?.code === 200) {
        ElMessage.success('转单成功');
        loadData();
      } else {
        ElMessage.error(res.data?.message || '转单失败');
      }
    })
    .catch(() => {});
};

const handleDeleteSelection = (row: SelectionListItem) => {
  ElMessageBox.confirm(`确认删除选品单 #${row.id} 吗？`, '删除确认', { type: 'warning' })
    .then(async () => {
      const res: any = await deleteSelectionList(row.id);
      if (res.data?.code === 200) {
        ElMessage.success('已删除');
        loadData();
      }
    })
    .catch(() => {});
};

const handleCompleteDelivery = async (row: any) => {
  const res: any = await updateDispatchStatus(row.id, 3);
  if (res.data?.code === 200) {
    ElMessage.success('已标记完成派送');
    loadData();
  }
};

const handleCancelDelivery = async (row: any) => {
  const res: any = await updateDispatchStatus(row.id, 0);
  if (res.data?.code === 200) {
    ElMessage.success('已退回待派送');
    loadData();
  }
};

const handleApproveDriver = async (driver: Driver) => {
  const res: any = await approveDriver(driver.id, { auditor: userStore.getUserInfo()?.username });
  if (res.data?.code === 200) {
    ElMessage.success('已审核通过');
    loadData();
  }
};

const handleRejectDriver = async (driver: Driver) => {
  const res: any = await rejectDriver(driver.id, { auditor: userStore.getUserInfo()?.username });
  if (res.data?.code === 200) {
    ElMessage.success('已拒绝申请');
    loadData();
  }
};

const handleResetWallet = (driver: Driver) => {
  ElMessageBox.confirm(`确认结算并清零司机「${driver.name}」的钱包余额吗？`, '结算清零', {
    type: 'warning'
  })
    .then(async () => {
      const res: any = await resetDriverMoney(driver.id, userStore.getUserInfo()?.username);
      if (res.data?.code === 200) {
        ElMessage.success('钱包已清零');
        loadData();
      }
    })
    .catch(() => {});
};

const handleDeleteDriver = (driver: Driver) => {
  ElMessageBox.confirm(`确认删除司机「${driver.name}」吗？`, '删除确认', { type: 'warning' })
    .then(async () => {
      const res: any = await deleteDriver(driver.id, userStore.getUserInfo()?.username);
      if (res.data?.code === 200) {
        ElMessage.success('已删除');
        loadData();
      }
    })
    .catch(() => {});
};

onMounted(loadData);
</script>

<template>
  <PageShell title="选品与派送履约" subtitle="客户选品单转单、实时派送调度与司机资质管理">
    <template #actions>
      <el-button @click="loadData">
        <el-icon><Refresh /></el-icon>
        <span>刷新</span>
      </el-button>
    </template>

    <template #tabs>
      <el-segmented v-model="activeTab" :options="tabOptions" @change="handleTabChange" />
    </template>

    <template #filters>
      <div style="display: flex; align-items: center; gap: 8px; flex-wrap: wrap">
        <el-input
          v-model="keyword"
          :placeholder="activeTab === 'driver' ? '搜索司机姓名 / 手机号' : '搜索单号 / 客户电话 / 地址'"
          clearable
          style="width: 220px"
        >
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>
        <el-select
          v-model="statusFilter"
          placeholder="全部状态"
          :clearable="activeTab !== 'delivery'"
          style="width: 124px"
          @change="handleStatusFilterChange"
        >
          <el-option v-for="o in currentStatusOptions" :key="o.value" :label="o.label" :value="o.value" />
        </el-select>
      </div>
    </template>

    <!-- 选品单 -->
    <el-table
      v-if="activeTab === 'selection'"
      :data="filteredSelections"
      v-loading="loading"
      height="100%"
      stripe
      style="width: 100%"
    >
      <el-table-column prop="id" label="ID" width="70" align="center" />
      <el-table-column prop="selection_no" label="选品单号" min-width="160" show-overflow-tooltip />
      <el-table-column prop="customer_phone" label="客户电话" width="130" />
      <el-table-column prop="delivery_address" label="配送地址" min-width="180" show-overflow-tooltip />
      <el-table-column label="状态" width="90" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="getOptionTagType(SELECTION_STATUS_OPTIONS, row.status)">
            {{ getOptionLabel(SELECTION_STATUS_OPTIONS, row.status) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="创建时间" width="150">
        <template #default="{ row }">{{ formatDateTime(row.create_time) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="220" fixed="right" align="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openSelectionDetail(row)">明细</el-button>
          <el-button v-if="row.status === 0" link type="primary" size="small" @click="handleMarkContacted(row)">已联系</el-button>
          <el-button link type="success" size="small" @click="handleConvertSelection(row)">转订单</el-button>
          <el-button link type="danger" size="small" @click="handleDeleteSelection(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 派送监控 -->
    <el-table
      v-else-if="activeTab === 'delivery'"
      :data="filteredDeliveries"
      v-loading="loading"
      height="100%"
      stripe
      style="width: 100%"
    >
      <el-table-column prop="order_no" label="订单号" min-width="170" show-overflow-tooltip />
      <el-table-column prop="customer_phone" label="客户电话" width="130" />
      <el-table-column prop="delivery_address" label="配送地址" min-width="180" show-overflow-tooltip />
      <el-table-column label="配送费" width="96" align="right">
        <template #default="{ row }">{{ formatMoney(row.delivery_fee) }}</template>
      </el-table-column>
      <el-table-column label="派送状态" width="96" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="getOptionTagType(DISPATCH_STATUS_OPTIONS, row.dispatch_status)">
            {{ getOptionLabel(DISPATCH_STATUS_OPTIONS, row.dispatch_status) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="派单时间" width="150">
        <template #default="{ row }">{{ formatDateTime(row.create_time) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="160" fixed="right" align="right">
        <template #default="{ row }">
          <el-button
            v-if="row.dispatch_status !== 3"
            link
            type="success"
            size="small"
            @click="handleCompleteDelivery(row)"
          >
            标记完成
          </el-button>
          <el-button
            v-if="row.dispatch_status === 1 || row.dispatch_status === 2"
            link
            type="warning"
            size="small"
            @click="handleCancelDelivery(row)"
          >
            退回待派
          </el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 司机审核 -->
    <el-table
      v-else
      :data="filteredDrivers"
      v-loading="loading"
      height="100%"
      stripe
      style="width: 100%"
    >
      <el-table-column prop="id" label="ID" width="76" align="center" />
      <el-table-column prop="name" label="姓名" min-width="130" />
      <el-table-column prop="phone" label="手机号" min-width="140" />
      <el-table-column label="钱包余额" min-width="120" align="right">
        <template #default="{ row }">{{ formatMoney((row as any).money) }}</template>
      </el-table-column>
      <el-table-column label="审核状态" width="110" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="getOptionTagType(DRIVER_AUDIT_OPTIONS, row.audit_status)">
            {{ getOptionLabel(DRIVER_AUDIT_OPTIONS, row.audit_status) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="210" fixed="right" align="right">
        <template #default="{ row }">
          <el-button
            v-if="row.audit_status !== 1"
            link
            type="success"
            size="small"
            @click="handleApproveDriver(row)"
          >
            通过
          </el-button>
          <el-button
            v-if="row.audit_status === 0"
            link
            type="warning"
            size="small"
            @click="handleRejectDriver(row)"
          >
            拒绝
          </el-button>
          <el-button link type="primary" size="small" @click="handleResetWallet(row)">结算清零</el-button>
          <el-button link type="danger" size="small" @click="handleDeleteDriver(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <template #footer>
      <el-pagination
        v-model:current-page="pagination.current"
        v-model:page-size="pagination.size"
        :total="pagination.total"
        :page-sizes="[12, 20, 50]"
        layout="total, sizes, prev, pager, next"
        background
        small
        @size-change="loadData"
        @current-change="loadData"
      />
    </template>
  </PageShell>

  <el-drawer v-model="selectionDetailDrawer" title="选品单商品明细" size="500px">
    <el-table :data="selectionItems" size="small" border style="width: 100%">
      <el-table-column label="商品型号 / 规格" min-width="180">
        <template #default="{ row }">
          <div style="font-weight: 600">{{ row.item_model || catalog.getById(row.item_id)?.model || `#${row.item_id}` }}</div>
          <div v-if="catalog.getById(row.item_id)?.specification" style="font-size: 11.5px; color: var(--text-muted)">
            {{ catalog.getById(row.item_id)?.specification }} · 余 {{ catalog.getById(row.item_id)?.total_amount ?? 0 }}
          </div>
        </template>
      </el-table-column>
      <el-table-column prop="amount" label="需求数量" width="90" align="center" />
    </el-table>
  </el-drawer>
</template>
