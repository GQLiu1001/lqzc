<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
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

async function load() {
  loading.value = true;
  try {
    const response = await instance.get('/manager/coupon-failures', { params: { limit: 100 } });
    rows.value = response.data.data || [];
  } finally {
    loading.value = false;
  }
}

async function retry(row: FailureRow) {
  await ElMessageBox.confirm(
    `请先按消息 ID ${row.message_id} 核对日志和发券记录。确定修复原因后重试吗？`,
    '确认重试', { type: 'warning' }
  );
  acting.value = row.message_id;
  try {
    await instance.post(`/manager/coupon-failures/${row.message_id}/retry`);
    ElMessage.success('已发起重试；请稍后核对最终状态');
    await load();
  } finally {
    acting.value = null;
  }
}

async function cancel(row: FailureRow) {
  await ElMessageBox.confirm(
    '请先确认券没有落库。取消会尝试补回 Redis 库存和用户领取次数；补偿不确定时后端会拒绝操作。确定继续吗？',
    '确认取消领取', { type: 'warning' }
  );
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
  <div style="padding: 20px">
    <h1>领券异常处理</h1>
    <p>这里列出生产端发送尝试耗尽、消费失败等待人工处理的请求。先核对消息 ID 对应的日志和发券记录，再决定重试或取消。</p>
    <el-button @click="load" :loading="loading">刷新</el-button>
    <el-table :data="rows" v-loading="loading" border style="margin-top: 16px">
      <el-table-column prop="message_id" label="消息 ID" min-width="280" />
      <el-table-column prop="customer_id" label="客户 ID" width="100" />
      <el-table-column prop="template_id" label="券模板 ID" width="110" />
      <el-table-column prop="title" label="优惠券" min-width="160" />
      <el-table-column prop="status" label="状态" width="110" />
      <el-table-column prop="retry_count" label="发布尝试" width="100" />
      <el-table-column prop="last_error" label="排查线索" min-width="250" />
      <el-table-column prop="updated_at" label="更新时间" min-width="180" />
      <el-table-column label="操作" width="180">
        <template #default="{ row }">
          <el-button size="small" type="primary" :loading="acting === row.message_id" :disabled="row.status !== 'REVIEW'" @click="retry(row)">重试</el-button>
          <el-button size="small" type="danger" :loading="acting === row.message_id" :disabled="row.status !== 'REVIEW' && row.status !== 'CANCELLING'" @click="cancel(row)">取消</el-button>
        </template>
      </el-table-column>
    </el-table>
  </div>
</template>
