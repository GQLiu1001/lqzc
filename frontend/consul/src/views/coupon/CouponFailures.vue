<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { CopyDocument, Refresh, Search, WarningFilled } from '@element-plus/icons-vue';
import { formatDateTime } from '@/constants/enums';
import instance from '@/utils/axios';

interface FailureRow {
  message_id: string;
  customer_id: number;
  template_id: number;
  title: string;
  status: string;
  last_error: string | null;
  retry_count: number;
  updated_at: string;
}

const rows = ref<FailureRow[]>([]);
const loading = ref(false);
const acting = ref<string | null>(null);
const keyword = ref('');
const statusFilter = ref('');

const statusMeta: Record<string, { label: string; type: 'warning' | 'danger' | 'info' | 'success' | 'primary' }> = {
  REVIEW: { label: '待人工核对', type: 'warning' },
  CANCELLING: { label: '取消补偿中', type: 'danger' },
  CANCELLED: { label: '已取消', type: 'info' },
  PENDING: { label: '待重试', type: 'primary' },
  SUCCESS: { label: '已恢复', type: 'success' }
};

const filteredRows = computed(() => {
  const kw = keyword.value.trim().toLowerCase();
  return rows.value.filter((row) => {
    const matchStatus = !statusFilter.value || row.status === statusFilter.value;
    const matchKw =
      !kw ||
      row.message_id?.toLowerCase().includes(kw) ||
      row.title?.toLowerCase().includes(kw) ||
      String(row.customer_id).includes(kw);
    return matchStatus && matchKw;
  });
});

const reviewCount = computed(() => rows.value.filter((r) => r.status === 'REVIEW').length);

async function load() {
  loading.value = true;
  try {
    const response = await instance.get('/manager/coupon-failures', { params: { limit: 100 } });
    rows.value = response.data.data || [];
  } catch (err) {
    console.error('加载领券异常记录失败:', err);
    ElMessage.error('加载异常队列失败');
  } finally {
    loading.value = false;
  }
}

async function copyMessageId(id: string) {
  try {
    await navigator.clipboard.writeText(id);
    ElMessage.success('已复制消息 ID');
  } catch {
    ElMessage.info(id);
  }
}

async function retry(row: FailureRow) {
  try {
    await ElMessageBox.confirm(
      `请先按消息 ID ${row.message_id} 核对日志与发券记录。确认已定位原因并重新投递吗？`,
      '确认重新投递',
      { type: 'warning', confirmButtonText: '确认重投', cancelButtonText: '取消' }
    );
  } catch {
    return;
  }
  acting.value = row.message_id;
  try {
    await instance.post(`/manager/coupon-failures/${row.message_id}/retry`);
    ElMessage.success('已发起重投，请稍后刷新核对最终状态');
    await load();
  } finally {
    acting.value = null;
  }
}

async function cancel(row: FailureRow) {
  try {
    await ElMessageBox.confirm(
      '请先确认优惠券未落库。取消将尝试幂等补回 Redis 库存与用户限领次数，若状态不确定后端会拒绝操作。确定继续吗？',
      '确认取消并补偿',
      { type: 'warning', confirmButtonText: '确认取消', cancelButtonText: '暂不操作' }
    );
  } catch {
    return;
  }
  acting.value = row.message_id;
  try {
    await instance.post(`/manager/coupon-failures/${row.message_id}/cancel`);
    ElMessage.success('已取消并补偿预扣');
    await load();
  } finally {
    acting.value = null;
  }
}

onMounted(load);
</script>

<template>
  <div class="failures-view">
    <!-- 顶部状态提示与筛选工具栏 -->
    <div class="failures-bar">
      <div class="bar-left">
        <div class="notice-pill" :class="{ clean: reviewCount === 0 }">
          <el-icon><WarningFilled /></el-icon>
          <span v-if="reviewCount > 0">当前有 <strong>{{ reviewCount }}</strong> 条待人工核对记录</span>
          <span v-else>当前无待核对异常，发券链路运行正常</span>
        </div>
        <span class="notice-tip">先核对消息 ID 日志与落库记录，再决定重投或取消补偿</span>
      </div>

      <div class="bar-right">
        <el-input
          v-model="keyword"
          placeholder="搜索消息ID / 客户ID / 券名"
          clearable
          style="width: 210px"
        >
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>
        <el-select v-model="statusFilter" placeholder="全部状态" clearable style="width: 124px">
          <el-option label="待人工核对" value="REVIEW" />
          <el-option label="取消补偿中" value="CANCELLING" />
          <el-option label="已取消" value="CANCELLED" />
        </el-select>
        <el-button :loading="loading" @click="load">
          <el-icon><Refresh /></el-icon>
          <span>刷新</span>
        </el-button>
      </div>
    </div>

    <!-- 异常队列主表 -->
    <div class="table-wrap">
      <el-table :data="filteredRows" v-loading="loading" height="100%" stripe style="width: 100%">
        <template #empty>
          <el-empty description="暂无领券异常记录" :image-size="72" />
        </template>

        <el-table-column label="消息 ID" min-width="230" show-overflow-tooltip>
          <template #default="{ row }">
            <div class="msg-id-cell">
              <span class="mono">{{ row.message_id }}</span>
              <el-button link size="small" @click="copyMessageId(row.message_id)" title="复制消息 ID">
                <el-icon><CopyDocument /></el-icon>
              </el-button>
            </div>
          </template>
        </el-table-column>

        <el-table-column prop="customer_id" label="客户ID" width="84" align="center" />
        <el-table-column prop="template_id" label="模板ID" width="84" align="center" />
        <el-table-column prop="title" label="优惠券" min-width="140" show-overflow-tooltip />

        <el-table-column label="状态" width="112" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="statusMeta[row.status]?.type || 'info'">
              {{ statusMeta[row.status]?.label || row.status }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column label="重试次数" width="88" align="center">
          <template #default="{ row }">
            <span class="retry-pill">{{ row.retry_count }} 次</span>
          </template>
        </el-table-column>

        <el-table-column prop="last_error" label="排查线索" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="err-text">{{ row.last_error || '-' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="更新时间" width="144" align="center">
          <template #default="{ row }">{{ formatDateTime(row.updated_at) }}</template>
        </el-table-column>

        <el-table-column label="操作" width="144" fixed="right" align="right">
          <template #default="{ row }">
            <el-button
              link
              type="primary"
              size="small"
              :loading="acting === row.message_id"
              :disabled="row.status !== 'REVIEW'"
              @click="retry(row)"
            >
              重投
            </el-button>
            <el-button
              link
              type="danger"
              size="small"
              :loading="acting === row.message_id"
              :disabled="row.status !== 'REVIEW' && row.status !== 'CANCELLING'"
              @click="cancel(row)"
            >
              取消补偿
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>
  </div>
</template>

<style scoped>
.failures-view {
  flex: 1;
  min-height: 0;
  height: 100%;
  display: flex;
  flex-direction: column;
  gap: clamp(8px, 1.1vh, 12px);
}

.failures-bar {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 14px;
  padding: clamp(8px, 1vh, 11px) clamp(10px, 1.2vw, 14px);
  background: var(--bg-canvas);
  border: 1px solid var(--border-subtle);
  border-radius: 10px;
}

.bar-left,
.bar-right {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.notice-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 10px;
  border-radius: 999px;
  background: var(--warning-soft);
  color: #b45309;
  font-size: 12.5px;
  font-weight: 500;
}

.notice-pill.clean {
  background: var(--success-soft);
  color: #047857;
}

.notice-tip {
  font-size: 12px;
  color: var(--text-muted);
}

.table-wrap {
  flex: 1;
  min-height: 0;
  overflow: hidden;
  border: 1px solid var(--border-color);
  border-radius: 10px;
  background: var(--bg-surface);
}

.msg-id-cell {
  display: flex;
  align-items: center;
  gap: 4px;
}

.mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12px;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
}

.retry-pill {
  font-size: 12px;
  font-weight: 600;
  color: var(--text-secondary);
  font-variant-numeric: tabular-nums;
}

.err-text {
  font-size: 12.5px;
  color: var(--text-secondary);
}
</style>
