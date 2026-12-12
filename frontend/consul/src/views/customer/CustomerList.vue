<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue';
import { ElMessage } from 'element-plus';
import { Plus, Refresh, Search } from '@element-plus/icons-vue';
import PageShell from '@/components/common/PageShell.vue';
import {
  createCustomer,
  getAdminCustomerDetail,
  getAdminCustomerList,
  getCustomerAddressesById,
  updateCustomerStatus,
  type CustomerAddress,
  type CustomerDetailResponse
} from '@/api/customer';
import { formatMoney } from '@/constants/enums';

const loading = ref(false);
const customerList = ref<any[]>([]);
const pagination = reactive({ current: 1, size: 12, total: 0 });
const searchForm = reactive({
  keyword: '',
  level: undefined as number | undefined,
  status: undefined as number | undefined
});

const levelOptions = [
  { label: '普通会员', value: 1, tag: 'info' as const },
  { label: '银卡会员', value: 2, tag: 'primary' as const },
  { label: '金卡会员', value: 3, tag: 'warning' as const },
  { label: '黑金会员', value: 4, tag: 'danger' as const }
];

const getLevelLabel = (level?: number) =>
  levelOptions.find((l) => l.value === level)?.label || `Lv.${level ?? '-'}`;

const getLevelTag = (level?: number) =>
  levelOptions.find((l) => l.value === level)?.tag || 'info';

const formatDateOnly = (val?: string | null) => {
  if (!val) return '-';
  return String(val).slice(0, 10);
};

const fetchCustomerList = async () => {
  loading.value = true;
  try {
    const res: any = await getAdminCustomerList({
      current: pagination.current,
      size: pagination.size,
      keyword: searchForm.keyword.trim() || undefined,
      level: searchForm.level,
      status: searchForm.status
    });
    const body = res.data;
    if (body?.code === 200 && body.data) {
      customerList.value = body.data.records || [];
      pagination.total = body.data.total || 0;
    } else {
      customerList.value = [];
      pagination.total = 0;
    }
  } catch (err) {
    console.error('获取客户列表失败:', err);
    ElMessage.error('获取客户列表失败');
  } finally {
    loading.value = false;
  }
};

const handleSearch = () => {
  pagination.current = 1;
  fetchCustomerList();
};

const handleReset = () => {
  searchForm.keyword = '';
  searchForm.level = undefined;
  searchForm.status = undefined;
  pagination.current = 1;
  fetchCustomerList();
};

// 客户详情抽屉
const detailDrawer = ref(false);
const detailLoading = ref(false);
const customerDetail = ref<CustomerDetailResponse | null>(null);
const addresses = ref<CustomerAddress[]>([]);

const openDetail = async (id: number) => {
  detailDrawer.value = true;
  detailLoading.value = true;
  customerDetail.value = null;
  addresses.value = [];
  try {
    const [detailRes, addrRes]: any[] = await Promise.all([
      getAdminCustomerDetail(id),
      getCustomerAddressesById(id).catch(() => ({ data: { data: [] } }))
    ]);
    if (detailRes.data?.code === 200) {
      customerDetail.value = detailRes.data.data;
    }
    addresses.value = addrRes.data?.data || [];
  } catch (err) {
    console.error('获取客户详情失败:', err);
    ElMessage.error('获取客户详情失败');
  } finally {
    detailLoading.value = false;
  }
};

// 新建客户抽屉
const createDrawer = ref(false);
const submitting = ref(false);
const createForm = reactive({
  phone: '',
  nickname: '',
  password: '',
  gender: 0,
  remark: ''
});

const openCreate = () => {
  Object.assign(createForm, { phone: '', nickname: '', password: '', gender: 0, remark: '' });
  createDrawer.value = true;
};

const submitCreate = async () => {
  if (!/^1[3-9]\d{9}$/.test(createForm.phone.trim())) {
    ElMessage.warning('请输入有效的 11 位手机号');
    return;
  }
  if (!createForm.nickname.trim()) {
    ElMessage.warning('请输入客户昵称');
    return;
  }
  submitting.value = true;
  try {
    const res: any = await createCustomer({
      phone: createForm.phone.trim(),
      nickname: createForm.nickname.trim(),
      password: createForm.password || undefined,
      gender: createForm.gender,
      remark: createForm.remark || undefined
    });
    if (res.data?.code === 200) {
      ElMessage.success('客户创建成功');
      createDrawer.value = false;
      fetchCustomerList();
    } else {
      ElMessage.error(res.data?.message || '创建失败');
    }
  } catch {
    ElMessage.error('创建客户失败');
  } finally {
    submitting.value = false;
  }
};

// 状态变更弹窗
const statusDialog = ref(false);
const currentCustomer = ref<any>(null);
const statusForm = reactive({ status: 1, reason: '' });

const openStatusDialog = (row: any) => {
  currentCustomer.value = row;
  statusForm.status = row.status === 1 ? 0 : 1;
  statusForm.reason = '';
  statusDialog.value = true;
};

const submitStatus = async () => {
  if (!currentCustomer.value) return;
  submitting.value = true;
  try {
    const res: any = await updateCustomerStatus(currentCustomer.value.id, { ...statusForm });
    if (res.data?.code === 200) {
      ElMessage.success('客户状态已更新');
      statusDialog.value = false;
      fetchCustomerList();
      if (detailDrawer.value && customerDetail.value?.base_info.id === currentCustomer.value.id) {
        openDetail(currentCustomer.value.id);
      }
    } else {
      ElMessage.error(res.data?.message || '操作失败');
    }
  } catch {
    ElMessage.error('操作失败');
  } finally {
    submitting.value = false;
  }
};

onMounted(fetchCustomerList);
</script>

<template>
  <PageShell title="客户管理" subtitle="商城会员档案、消费资产概览与账号状态管控">
    <template #actions>
      <el-button type="primary" @click="openCreate">
        <el-icon><Plus /></el-icon>
        <span>新建客户</span>
      </el-button>
    </template>

    <template #filters>
      <div class="filter-group">
        <el-input
          v-model="searchForm.keyword"
          placeholder="搜索昵称 / 手机号"
          clearable
          style="width: 200px"
          @keyup.enter="handleSearch"
        >
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>
        <el-select v-model="searchForm.level" placeholder="全部等级" clearable style="width: 124px" @change="handleSearch">
          <el-option v-for="l in levelOptions" :key="l.value" :label="l.label" :value="l.value" />
        </el-select>
        <el-select v-model="searchForm.status" placeholder="全部状态" clearable style="width: 112px" @change="handleSearch">
          <el-option label="正常" :value="1" />
          <el-option label="停用" :value="0" />
        </el-select>
      </div>
      <div class="filter-group">
        <el-button type="primary" plain @click="handleSearch">查询</el-button>
        <el-button @click="handleReset">
          <el-icon><Refresh /></el-icon>
          <span>重置</span>
        </el-button>
      </div>
    </template>

    <el-table :data="customerList" v-loading="loading" height="100%" stripe style="width: 100%">
      <el-table-column prop="id" label="ID" width="72" align="center" />
      <el-table-column label="客户" min-width="160" show-overflow-tooltip>
        <template #default="{ row }">
          <div class="customer-cell">
            <el-avatar v-if="row.avatar" :src="row.avatar" :size="30" />
            <span v-else class="mini-avatar">{{ (row.nickname || '客').slice(0, 1) }}</span>
            <span class="nick">{{ row.nickname || '-' }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column prop="phone" label="手机号" min-width="130" />
      <el-table-column label="会员等级" min-width="110" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="getLevelTag(row.level)">{{ getLevelLabel(row.level) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="90" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="row.status === 1 ? 'success' : 'danger'">
            {{ row.status === 1 ? '正常' : '停用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="register_channel" label="注册渠道" min-width="100" align="center">
        <template #default="{ row }">{{ row.register_channel || '-' }}</template>
      </el-table-column>
      <el-table-column label="注册时间" width="116" align="center">
        <template #default="{ row }">{{ formatDateOnly(row.create_time) }}</template>
      </el-table-column>
      <el-table-column label="操作" fixed="right" width="130" align="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openDetail(row.id)">详情</el-button>
          <el-button
            link
            :type="row.status === 1 ? 'danger' : 'success'"
            size="small"
            @click="openStatusDialog(row)"
          >
            {{ row.status === 1 ? '停用' : '启用' }}
          </el-button>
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
        @size-change="fetchCustomerList"
        @current-change="fetchCustomerList"
      />
    </template>
  </PageShell>

  <!-- 客户详情抽屉 -->
  <el-drawer v-model="detailDrawer" title="客户档案详情" size="520px">
    <div v-loading="detailLoading" class="drawer-content">
      <template v-if="customerDetail">
        <div class="profile-banner">
          <el-avatar
            v-if="customerDetail.base_info.avatar"
            :src="customerDetail.base_info.avatar"
            :size="50"
          />
          <div v-else class="banner-avatar">{{ (customerDetail.base_info.nickname || '客').slice(0, 1) }}</div>
          <div class="banner-info">
            <div class="banner-name">
              <span>{{ customerDetail.base_info.nickname }}</span>
              <el-tag size="small" :type="customerDetail.base_info.status === 1 ? 'success' : 'danger'">
                {{ customerDetail.base_info.status === 1 ? '正常' : '已停用' }}
              </el-tag>
            </div>
            <div class="banner-sub">
              {{ customerDetail.base_info.phone }} · {{ customerDetail.base_info.level_name }} · 注册于
              {{ formatDateOnly(customerDetail.base_info.create_time) }}
            </div>
          </div>
        </div>

        <div class="stat-grid">
          <div class="stat-tile">
            <span class="stat-label">积分余额</span>
            <strong class="stat-num">{{ customerDetail.assets.points_balance ?? 0 }}</strong>
          </div>
          <div class="stat-tile">
            <span class="stat-label">优惠券</span>
            <strong class="stat-num">{{ customerDetail.assets.coupon_count ?? 0 }} 张</strong>
          </div>
          <div class="stat-tile">
            <span class="stat-label">累计订单</span>
            <strong class="stat-num">{{ customerDetail.stats.total_orders ?? 0 }} 单</strong>
          </div>
          <div class="stat-tile">
            <span class="stat-label">累计消费</span>
            <strong class="stat-num accent">{{ formatMoney(customerDetail.stats.total_spent) }}</strong>
          </div>
        </div>

        <div class="section-heading">收货地址（{{ addresses.length }}）</div>
        <div v-if="addresses.length === 0" class="empty-addr">暂无保存的收货地址</div>
        <div v-else class="addr-list">
          <div v-for="addr in addresses" :key="addr.id" class="addr-card">
            <div class="addr-top">
              <strong>{{ addr.receiver_name }}</strong>
              <span>{{ addr.receiver_phone }}</span>
              <el-tag v-if="addr.is_default === 1" size="small" type="primary" effect="plain">默认</el-tag>
            </div>
            <div class="addr-detail">
              {{ addr.province }}{{ addr.city }}{{ addr.district }} {{ addr.detail }}
            </div>
          </div>
        </div>
      </template>
    </div>
  </el-drawer>

  <!-- 新建客户抽屉 -->
  <el-drawer v-model="createDrawer" title="新建客户" size="420px">
    <el-form label-position="top" :model="createForm">
      <el-form-item label="手机号" required>
        <el-input v-model="createForm.phone" placeholder="请输入 11 位手机号" maxlength="11" />
      </el-form-item>
      <el-form-item label="客户昵称" required>
        <el-input v-model="createForm.nickname" placeholder="请输入昵称" />
      </el-form-item>
      <el-form-item label="初始密码">
        <el-input v-model="createForm.password" type="password" placeholder="留空则默认手机号后 6 位" show-password />
      </el-form-item>
      <el-form-item label="性别">
        <el-radio-group v-model="createForm.gender">
          <el-radio :value="0">保密</el-radio>
          <el-radio :value="1">男</el-radio>
          <el-radio :value="2">女</el-radio>
        </el-radio-group>
      </el-form-item>
      <el-form-item label="备注">
        <el-input v-model="createForm.remark" type="textarea" :rows="2" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="createDrawer = false">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="submitCreate">确认创建</el-button>
    </template>
  </el-drawer>

  <!-- 状态变更弹窗 -->
  <el-dialog
    v-model="statusDialog"
    :title="currentCustomer?.status === 1 ? '停用客户账号' : '启用客户账号'"
    width="400px"
    align-center
  >
    <el-form label-position="top">
      <el-form-item v-if="currentCustomer?.status === 1" label="停用原因">
        <el-input v-model="statusForm.reason" type="textarea" :rows="3" placeholder="请输入停用原因" />
      </el-form-item>
      <el-alert v-else type="info" :closable="false" show-icon title="确认恢复该客户账号正常登录与下单权限吗？" />
    </el-form>
    <template #footer>
      <el-button @click="statusDialog = false">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="submitStatus">确认</el-button>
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

.customer-cell {
  display: flex;
  align-items: center;
  gap: 8px;
}

.mini-avatar {
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: var(--brand-primary-soft);
  color: var(--brand-primary);
  font-size: 12px;
  font-weight: 700;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.nick {
  font-weight: 600;
  color: var(--text-primary);
}

.drawer-content {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.profile-banner {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 14px;
  border-radius: 12px;
  background: var(--bg-canvas);
  border: 1px solid var(--border-color);
}

.banner-avatar {
  width: 50px;
  height: 50px;
  border-radius: 50%;
  background: linear-gradient(135deg, #2563eb, #4f46e5);
  color: #ffffff;
  font-size: 20px;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.banner-name {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 16px;
  font-weight: 700;
  color: var(--text-primary);
}

.banner-sub {
  margin-top: 4px;
  font-size: 12.5px;
  color: var(--text-muted);
}

.stat-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 10px;
}

.stat-tile {
  padding: 12px 14px;
  border-radius: 10px;
  background: var(--bg-canvas);
  border: 1px solid var(--border-subtle);
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.stat-label {
  font-size: 12px;
  color: var(--text-muted);
}

.stat-num {
  font-size: 20px;
  font-weight: 700;
  color: var(--text-primary);
  font-variant-numeric: tabular-nums;
}

.stat-num.accent {
  color: var(--brand-primary);
}

.section-heading {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--text-primary);
}

.empty-addr {
  padding: 18px;
  text-align: center;
  color: var(--text-muted);
  font-size: 13px;
  background: var(--bg-canvas);
  border-radius: 10px;
}

.addr-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.addr-card {
  padding: 10px 12px;
  border-radius: 10px;
  border: 1px solid var(--border-color);
  background: var(--bg-surface);
}

.addr-top {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--text-primary);
}

.addr-detail {
  margin-top: 4px;
  font-size: 12.5px;
  color: var(--text-secondary);
}
</style>
