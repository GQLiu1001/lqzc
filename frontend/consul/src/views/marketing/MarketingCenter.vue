<script setup lang="ts">
import { ref } from 'vue';
import PageShell from '@/components/common/PageShell.vue';
import CouponList from '@/views/coupon/CouponList.vue';
import CouponFailures from '@/views/coupon/CouponFailures.vue';
import PointsList from '@/views/points/PointsList.vue';
import MemberLevelList from '@/views/member/MemberLevelList.vue';

const activeTab = ref<'coupon' | 'failures' | 'points' | 'member'>('coupon');

const tabOptions = [
  { label: '优惠券管理', value: 'coupon' },
  { label: '领券异常处理', value: 'failures' },
  { label: '积分管理', value: 'points' },
  { label: '会员等级', value: 'member' }
];
</script>

<template>
  <PageShell title="营销中心" subtitle="优惠券投放、秒杀领券异常核对、积分流水与会员等级配置">
    <template #tabs>
      <el-segmented v-model="activeTab" :options="tabOptions" />
    </template>

    <div class="embedded-pane">
      <CouponList v-if="activeTab === 'coupon'" />
      <CouponFailures v-else-if="activeTab === 'failures'" />
      <PointsList v-else-if="activeTab === 'points'" />
      <MemberLevelList v-else />
    </div>
  </PageShell>
</template>

<style scoped>
.embedded-pane {
  flex: 1;
  min-height: 0;
  overflow: hidden;
  display: flex;
  flex-direction: column;
}

.embedded-pane :deep(h1),
.embedded-pane :deep(hr) {
  display: none !important;
}
</style>
