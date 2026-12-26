<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue';
import * as echarts from 'echarts/core';
import { BarChart, LineChart } from 'echarts/charts';
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components';
import { CanvasRenderer } from 'echarts/renderers';
import { useRouter } from 'vue-router';
import { Box, Document, Search, Service, Upload } from '@element-plus/icons-vue';
import { fetchSalesTrend, fetchTopProducts } from '@/api/sales';
import { useUserStore } from '@/stores/user';

echarts.use([BarChart, LineChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer]);

const router = useRouter();
const userStore = useUserStore();

const salesData = ref<{ dates: string[]; salesValues: number[]; amounts: number[] }>({
  dates: [],
  salesValues: [],
  amounts: []
});
const topProducts = ref<{ model: string; amount: number }[]>([]);
const loading = ref(false);
const agentEnabled = ref(false);

const salesChartRef = ref<HTMLElement | null>(null);
let salesChart: echarts.ECharts | null = null;
let resizeObserver: ResizeObserver | null = null;

const greetingName = computed(() => userStore.getUserInfo()?.username || '管理员');

const totalSales12m = computed(() =>
  salesData.value.salesValues.reduce((sum, v) => sum + Number(v || 0), 0)
);

const totalRevenue12m = computed(() =>
  salesData.value.amounts.reduce((sum, v) => sum + Number(v || 0), 0)
);

const currentMonthSales = computed(() => {
  const arr = salesData.value.salesValues;
  return arr.length > 0 ? Number(arr[arr.length - 1] || 0) : 0;
});

const topOneProduct = computed(() => topProducts.value[0] || null);

const maxTopAmount = computed(() => {
  if (topProducts.value.length === 0) return 1;
  return Math.max(...topProducts.value.map((p) => Number(p.amount || 0)), 1);
});

const formatCurrency = (val: number) =>
  `¥${Number(val || 0).toLocaleString('zh-CN', { maximumFractionDigits: 0 })}`;

const generateDateLabels = (year: number, month: number, length: number): string[] => {
  const dates: string[] = [];
  let y = year;
  let m = month;
  for (let i = 0; i < length; i++) {
    dates.push(`${y}-${m < 10 ? `0${m}` : m}`);
    m--;
    if (m <= 0) {
      m = 12;
      y--;
    }
  }
  return dates;
};

const fetchSalesData = async () => {
  try {
    const now = new Date();
    const year = now.getFullYear();
    const month = now.getMonth() + 1;
    const length = 12;

    const response = await fetchSalesTrend(year, month, length);
    if (response.data.code === 200 && Array.isArray(response.data.data)) {
      const apiData = response.data.data;
      const dates = generateDateLabels(year, month, length);
      const salesValues = apiData.map((item: any) => (item ? Number(item.total_amount || 0) : 0));
      const amounts = apiData.map((item: any) => (item ? Number(item.total_price || 0) : 0));

      salesData.value = {
        dates: dates.reverse(),
        salesValues: salesValues.reverse(),
        amounts: amounts.reverse()
      };
    } else {
      salesData.value = { dates: [], salesValues: [], amounts: [] };
    }
  } catch (error) {
    console.error('获取销售趋势数据失败:', error);
    salesData.value = { dates: [], salesValues: [], amounts: [] };
  }
};

const fetchTopProductsData = async () => {
  try {
    const response = await fetchTopProducts();
    if (response.data.code === 200 && Array.isArray(response.data.data)) {
      topProducts.value = response.data.data;
    } else {
      topProducts.value = [];
    }
  } catch (error) {
    console.error('获取热销商品数据失败:', error);
    topProducts.value = [];
  }
};

const renderSalesChart = () => {
  if (!salesChartRef.value) return;
  if (!salesChart) {
    salesChart = echarts.init(salesChartRef.value);
  }

  salesChart.setOption({
    tooltip: {
      trigger: 'axis',
      backgroundColor: '#0f172a',
      borderWidth: 0,
      textStyle: { color: '#f8fafc', fontSize: 12 },
      axisPointer: { type: 'shadow', shadowStyle: { color: 'rgba(37, 99, 235, 0.06)' } }
    },
    legend: {
      data: ['销量（件）', '销售额（元）'],
      right: 12,
      top: 0,
      textStyle: { color: '#64748b', fontSize: 12 }
    },
    grid: { left: 16, right: 16, top: 42, bottom: 12, containLabel: true },
    xAxis: {
      type: 'category',
      data: salesData.value.dates,
      axisLine: { lineStyle: { color: '#e2e8f0' } },
      axisTick: { show: false },
      axisLabel: { color: '#64748b', fontSize: 12 }
    },
    yAxis: [
      {
        type: 'value',
        name: '销量',
        nameTextStyle: { color: '#94a3b8', fontSize: 11 },
        splitLine: { lineStyle: { color: '#f1f5f9', type: 'dashed' } },
        axisLabel: { color: '#64748b', fontSize: 12 }
      },
      {
        type: 'value',
        name: '金额（元）',
        nameTextStyle: { color: '#94a3b8', fontSize: 11 },
        splitLine: { show: false },
        axisLabel: { color: '#64748b', fontSize: 12 }
      }
    ],
    series: [
      {
        name: '销量（件）',
        type: 'bar',
        barMaxWidth: 24,
        data: salesData.value.salesValues,
        yAxisIndex: 0,
        itemStyle: {
          borderRadius: [6, 6, 0, 0],
          color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
            { offset: 0, color: '#3b82f6' },
            { offset: 1, color: '#93c5fd' }
          ])
        }
      },
      {
        name: '销售额（元）',
        type: 'line',
        smooth: true,
        symbol: 'circle',
        symbolSize: 7,
        data: salesData.value.amounts,
        yAxisIndex: 1,
        lineStyle: { width: 2.5, color: '#10b981' },
        itemStyle: { color: '#10b981', borderWidth: 2, borderColor: '#ffffff' },
        areaStyle: {
          color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
            { offset: 0, color: 'rgba(16, 185, 129, 0.22)' },
            { offset: 1, color: 'rgba(16, 185, 129, 0.01)' }
          ])
        }
      }
    ]
  });
};

const loadAllData = async () => {
  loading.value = true;
  try {
    await Promise.all([fetchSalesData(), fetchTopProductsData()]);
    await nextTick();
    renderSalesChart();
  } finally {
    loading.value = false;
  }
};

onMounted(async () => {
  fetch('/api/agent/status')
    .then((r) => (r.ok ? r.json() : null))
    .then((json) => {
      if (json?.data?.enabled === true) {
        agentEnabled.value = true;
      }
    })
    .catch(() => {});
  await loadAllData();
  if (salesChartRef.value && typeof ResizeObserver !== 'undefined') {
    resizeObserver = new ResizeObserver(() => {
      salesChart?.resize();
    });
    resizeObserver.observe(salesChartRef.value);
  }
});

onBeforeUnmount(() => {
  resizeObserver?.disconnect();
  resizeObserver = null;
  salesChart?.dispose();
  salesChart = null;
});
</script>

<template>
  <div class="overview">
    <!-- 顶部欢迎与快捷操作 -->
    <div class="overview-header">
      <div>
        <h1 class="overview-title">你好，{{ greetingName }}</h1>
        <p class="overview-sub">陶选商城与多仓履约运营数据概览</p>
      </div>
      <div class="quick-actions">
        <el-button @click="router.push('/dashboard/inventory/query')">
          <el-icon><Search /></el-icon>
          <span>库存台账</span>
        </el-button>
        <el-button @click="router.push('/dashboard/inventory/ledger')">
          <el-icon><Upload /></el-icon>
          <span>库存流水</span>
        </el-button>
        <el-button @click="router.push('/dashboard/order/list')">
          <el-icon><Document /></el-icon>
          <span>订单中心</span>
        </el-button>
        <el-button v-if="agentEnabled" type="primary" @click="router.push('/dashboard/ai/workbench')">
          <el-icon><Service /></el-icon>
          <span>AI 工作台</span>
        </el-button>
      </div>
    </div>

    <!-- KPI 统计卡 -->
    <div class="kpi-grid">
      <div class="kpi-card">
        <div class="kpi-label">近 12 月累计销量</div>
        <div class="kpi-value">{{ totalSales12m.toLocaleString('zh-CN') }}</div>
        <div class="kpi-foot">单位：件 / 片</div>
      </div>
      <div class="kpi-card">
        <div class="kpi-label">近 12 月累计销售额</div>
        <div class="kpi-value accent">{{ formatCurrency(totalRevenue12m) }}</div>
        <div class="kpi-foot">含商城与门店订单</div>
      </div>
      <div class="kpi-card">
        <div class="kpi-label">本月实时销量</div>
        <div class="kpi-value">{{ currentMonthSales.toLocaleString('zh-CN') }}</div>
        <div class="kpi-foot">最新统计月份</div>
      </div>
      <div class="kpi-card">
        <div class="kpi-label">热销 TOP 1 型号</div>
        <div class="kpi-value model">{{ topOneProduct ? topOneProduct.model : '--' }}</div>
        <div class="kpi-foot">
          {{ topOneProduct ? `累计售出 ${topOneProduct.amount} 件` : '暂无榜单数据' }}
        </div>
      </div>
    </div>

    <!-- 主体图表 + 热销榜 -->
    <div class="main-grid">
      <section class="panel chart-panel">
        <div class="panel-head">
          <div>
            <h2 class="panel-title">近 12 个月销售趋势</h2>
            <p class="panel-desc">月度销量与销售金额联动对比</p>
          </div>
          <el-button text size="small" :loading="loading" @click="loadAllData">刷新数据</el-button>
        </div>
        <div ref="salesChartRef" class="chart-box"></div>
      </section>

      <section class="panel rank-panel">
        <div class="panel-head">
          <div>
            <h2 class="panel-title">热销商品 TOP 5</h2>
            <p class="panel-desc">按累计销量实时排序</p>
          </div>
          <el-icon class="panel-icon"><Box /></el-icon>
        </div>

        <div v-if="topProducts.length === 0" class="empty-rank">暂无热销商品数据</div>

        <div v-else class="rank-list">
          <div v-for="(item, idx) in topProducts" :key="item.model" class="rank-item">
            <div class="rank-top">
              <div class="rank-left">
                <span class="rank-badge" :class="`top-${idx + 1}`">{{ idx + 1 }}</span>
                <span class="rank-model">{{ item.model }}</span>
              </div>
              <span class="rank-amount">{{ item.amount }} 件</span>
            </div>
            <div class="rank-bar-track">
              <div
                class="rank-bar-fill"
                :style="{ width: `${Math.max(8, Math.round((item.amount / maxTopAmount) * 100))}%` }"
              ></div>
            </div>
          </div>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.overview {
  flex: 1;
  min-height: 0;
  height: 100%;
  display: flex;
  flex-direction: column;
  gap: clamp(10px, 1.5vh, 16px);
  overflow: hidden;
}

.overview-header {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding-bottom: clamp(8px, 1.2vh, 12px);
  border-bottom: 1px solid var(--border-subtle);
}

.overview-title {
  margin: 0;
  font-size: clamp(18px, 2vh, 21px);
  font-weight: 700;
  color: var(--text-primary);
  letter-spacing: -0.02em;
}

.overview-sub {
  margin: 2px 0 0;
  font-size: 12.5px;
  color: var(--text-muted);
}

.quick-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.kpi-grid {
  flex-shrink: 0;
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: clamp(10px, 1.2vw, 14px);
}

.kpi-card {
  background: var(--bg-canvas);
  border: 1px solid var(--border-color);
  border-radius: 10px;
  padding: clamp(10px, 1.3vh, 14px) clamp(12px, 1.3vw, 16px);
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.kpi-label {
  font-size: 12px;
  font-weight: 500;
  color: var(--text-muted);
}

.kpi-value {
  font-size: clamp(20px, 2.5vh, 24px);
  font-weight: 700;
  color: var(--text-primary);
  letter-spacing: -0.02em;
  font-variant-numeric: tabular-nums;
  line-height: 1.2;
}

.kpi-value.accent {
  color: var(--brand-primary);
}

.kpi-value.model {
  font-size: clamp(16px, 2vh, 19px);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.kpi-foot {
  font-size: 11.5px;
  color: #94a3b8;
}

.main-grid {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: 1.9fr 1fr;
  gap: clamp(10px, 1.3vw, 16px);
}

.panel {
  min-height: 0;
  background: var(--bg-surface);
  border: 1px solid var(--border-color);
  border-radius: 12px;
  padding: clamp(12px, 1.5vh, 16px) clamp(14px, 1.5vw, 18px);
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.panel-head {
  flex-shrink: 0;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  margin-bottom: clamp(8px, 1.2vh, 12px);
}

.panel-title {
  margin: 0;
  font-size: 14.5px;
  font-weight: 600;
  color: var(--text-primary);
}

.panel-desc {
  margin: 2px 0 0;
  font-size: 11.5px;
  color: var(--text-muted);
}

.panel-icon {
  font-size: 17px;
  color: #94a3b8;
}

.chart-box {
  flex: 1;
  min-height: clamp(200px, 32vh, 360px);
  width: 100%;
}

.empty-rank {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--text-muted);
  font-size: 13px;
}

.rank-list {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: clamp(8px, 1.2vh, 14px);
}

.rank-item {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.rank-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.rank-left {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.rank-badge {
  width: 20px;
  height: 20px;
  border-radius: 6px;
  background: var(--bg-subtle);
  color: var(--text-secondary);
  font-size: 11.5px;
  font-weight: 700;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.rank-badge.top-1 {
  background: #fef3c7;
  color: #b45309;
}

.rank-badge.top-2 {
  background: #e2e8f0;
  color: #334155;
}

.rank-badge.top-3 {
  background: #ffedd5;
  color: #c2410c;
}

.rank-model {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.rank-amount {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-secondary);
  font-variant-numeric: tabular-nums;
  flex-shrink: 0;
}

.rank-bar-track {
  height: 6px;
  width: 100%;
  border-radius: 999px;
  background: var(--bg-subtle);
  overflow: hidden;
}

.rank-bar-fill {
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, #3b82f6 0%, #6366f1 100%);
  transition: width 0.35s ease;
}

@media (max-width: 1100px) {
  .overview {
    overflow: auto;
  }
  .kpi-grid {
    grid-template-columns: repeat(2, 1fr);
  }
  .main-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 640px) {
  .kpi-grid {
    grid-template-columns: 1fr;
  }
}
</style>
