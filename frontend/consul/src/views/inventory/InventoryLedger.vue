<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { Refresh } from '@element-plus/icons-vue';
import PageShell from '@/components/common/PageShell.vue';
import { deleteInventoryLog, updateInventoryLog } from '@/api/logs';
import axios from '@/utils/axios';
import type { LogRecord, LogsChangeReq } from '@/types/interfaces';
import {
  LOG_TYPE_OPTIONS,
  WAREHOUSE_OPTIONS,
  formatDateTime,
  getOptionLabel,
  getOptionTagType
} from '@/constants/enums';
import { useInventoryCatalogStore } from '@/stores/inventoryCatalog';

const catalog = useInventoryCatalogStore();

const activeLogType = ref<number>(1);
const loading = ref(false);
const rows = ref<LogRecord[]>([]);
const total = ref(0);
const dateRange = ref<[string, string] | null>(null);

const pagination = reactive({
  current: 1,
  size: 12
});

const fetchLogs = async () => {
  loading.value = true;
  try {
    const params: Record<string, any> = {
      current: pagination.current,
      size: pagination.size,
      logType: activeLogType.value
    };
    if (dateRange.value?.length === 2) {
      params.startTime = dateRange.value[0];
      params.endTime = dateRange.value[1];
    }
    const res: any = await axios.get('/logs/list', { params });
    const body = res.data;
    if (body?.code === 200 && body.data) {
      rows.value = body.data.records || [];
      total.value = body.data.total || 0;
    } else {
      rows.value = [];
      total.value = 0;
    }
  } catch (err) {
    console.error('查询库存流水失败:', err);
    ElMessage.error('加载库存流水失败');
  } finally {
    loading.value = false;
  }
};

const handleTabChange = () => {
  pagination.current = 1;
  fetchLogs();
};

const handleReset = () => {
  dateRange.value = null;
  pagination.current = 1;
  fetchLogs();
};

// 冲正重入弹窗
const reversalDialog = ref(false);
const reversalSubmitting = ref(false);
const reversalForm = reactive<LogsChangeReq>({
  id: 0,
  item_id: 0,
  log_type: 1,
  amount_change: 0,
  source_warehouse: undefined,
  target_warehouse: undefined,
  remark: ''
});

const openReversal = (row: LogRecord) => {
  Object.assign(reversalForm, {
    id: row.id,
    item_id: row.item_id,
    log_type: row.log_type,
    amount_change: Math.abs(row.amount_change || 0),
    source_warehouse: row.source_warehouse,
    target_warehouse: row.target_warehouse,
    remark: row.remark || ''
  });
  reversalDialog.value = true;
};

const submitReversal = async () => {
  reversalSubmitting.value = true;
  try {
    const res: any = await updateInventoryLog({ ...reversalForm });
    if (res.data?.code === 200) {
      ElMessage.success('冲正重入成功，原记录已作废并生成新流水');
      reversalDialog.value = false;
      fetchLogs();
    } else {
      ElMessage.error(res.data?.message || '冲正失败');
    }
  } catch {
    ElMessage.error('冲正重入失败');
  } finally {
    reversalSubmitting.value = false;
  }
};

const handleDelete = (row: LogRecord) => {
  ElMessageBox.confirm(`确认删除流水记录 #${row.id} 吗？`, '删除确认', {
    type: 'warning',
    confirmButtonText: '删除',
    cancelButtonText: '取消'
  })
    .then(async () => {
      const res: any = await deleteInventoryLog(row.id);
      if (res.data?.code === 200) {
        ElMessage.success('已删除');
        fetchLogs();
      } else {
        ElMessage.error(res.data?.message || '删除失败');
      }
    })
    .catch(() => {});
};

onMounted(() => {
  catalog.ensureLoaded();
  fetchLogs();
});
</script>

<template>
  <PageShell title="库存流水与冲正" subtitle="统一追踪入库、出库、跨仓调拨记录与日志冲正补偿">
    <template #tabs>
      <el-segmented
        v-model="activeLogType"
        :options="LOG_TYPE_OPTIONS.map((o) => ({ label: o.label, value: o.value }))"
        @change="handleTabChange"
      />
    </template>

    <template #filters>
      <div class="filter-row">
        <el-date-picker
          v-model="dateRange"
          type="daterange"
          value-format="YYYY-MM-DD"
          range-separator="至"
          start-placeholder="开始日期"
          end-placeholder="结束日期"
          style="width: 260px"
          @change="handleTabChange"
        />
        <el-button type="primary" plain @click="handleTabChange">查询</el-button>
        <el-button @click="handleReset">
          <el-icon><Refresh /></el-icon>
          <span>重置</span>
        </el-button>
      </div>
    </template>

    <el-table :data="rows" v-loading="loading" height="100%" stripe style="width: 100%">
      <el-table-column prop="id" label="流水ID" width="76" align="center" />
      <el-table-column label="商品型号 / 规格" min-width="180" show-overflow-tooltip>
        <template #default="{ row }">
          <div class="item-model">{{ catalog.getById(row.item_id)?.model || `商品 #${row.item_id}` }}</div>
          <div v-if="catalog.getById(row.item_id)?.specification" class="item-spec">
            {{ catalog.getById(row.item_id)?.specification }}
          </div>
        </template>
      </el-table-column>
      <el-table-column label="类型" width="94" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="getOptionTagType(LOG_TYPE_OPTIONS, row.log_type)">
            {{ getOptionLabel(LOG_TYPE_OPTIONS, row.log_type) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="数量变动" width="110" align="right">
        <template #default="{ row }">
          <span :class="row.amount_change >= 0 ? 'delta-plus' : 'delta-minus'">
            {{ row.amount_change > 0 ? `+${row.amount_change}` : row.amount_change }}
          </span>
        </template>
      </el-table-column>
      <el-table-column label="仓库流向" width="140" align="center">
        <template #default="{ row }">
          <span v-if="row.source_warehouse || row.target_warehouse">
            {{ row.source_warehouse ?? '-' }} → {{ row.target_warehouse ?? '-' }}
          </span>
          <span v-else class="muted">-</span>
        </template>
      </el-table-column>
      <el-table-column prop="remark" label="备注" min-width="200" show-overflow-tooltip />
      <el-table-column label="发生时间" width="150">
        <template #default="{ row }">{{ formatDateTime(row.create_time) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="140" fixed="right" align="right">
        <template #default="{ row }">
          <el-button
            v-if="row.log_type === 1 || row.log_type === 3"
            link
            type="primary"
            size="small"
            @click="openReversal(row)"
          >
            冲正重入
          </el-button>
          <el-button link type="danger" size="small" @click="handleDelete(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <template #footer>
      <el-pagination
        v-model:current-page="pagination.current"
        v-model:page-size="pagination.size"
        :total="total"
        :page-sizes="[12, 20, 50]"
        layout="total, sizes, prev, pager, next"
        background
        small
        @size-change="fetchLogs"
        @current-change="fetchLogs"
      />
    </template>
  </PageShell>

  <el-dialog v-model="reversalDialog" title="日志冲正与重入" width="440px" align-center>
    <el-alert
      type="info"
      :closable="false"
      show-icon
      title="系统将作废原记录并自动生成反向冲正日志，再按新参数重入库存。"
      style="margin-bottom: 14px"
    />
    <el-form label-position="top" :model="reversalForm">
      <el-form-item label="关联商品">
        <el-input :model-value="catalog.formatItemLabel(reversalForm.item_id)" disabled />
      </el-form-item>
      <el-form-item label="更正后数量">
        <el-input-number v-model="reversalForm.amount_change" :min="1" style="width: 100%" />
      </el-form-item>
      <div v-if="reversalForm.log_type === 3" class="pair-grid">
        <el-form-item label="源仓库">
          <el-select v-model="reversalForm.source_warehouse" style="width: 100%">
            <el-option v-for="w in WAREHOUSE_OPTIONS" :key="w.value" :label="w.label" :value="w.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="目标仓库">
          <el-select v-model="reversalForm.target_warehouse" style="width: 100%">
            <el-option v-for="w in WAREHOUSE_OPTIONS" :key="w.value" :label="w.label" :value="w.value" />
          </el-select>
        </el-form-item>
      </div>
      <el-form-item label="冲正说明">
        <el-input v-model="reversalForm.remark" type="textarea" :rows="2" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="reversalDialog = false">取消</el-button>
      <el-button type="primary" :loading="reversalSubmitting" @click="submitReversal">确认冲正重入</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.filter-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.delta-plus {
  font-weight: 600;
  color: var(--success);
}

.delta-minus {
  font-weight: 600;
  color: var(--danger);
}

.muted {
  color: #cbd5e1;
}

.pair-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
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
</style>
