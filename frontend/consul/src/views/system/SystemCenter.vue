<script setup lang="ts">
import { ref } from 'vue';
import PageShell from '@/components/common/PageShell.vue';
import SystemUser from '@/views/system/SystemUser.vue';
import SystemRoles from '@/views/system/SystemRoles.vue';

const activeTab = ref<'user' | 'roles'>('user');

const tabOptions = [
  { label: '个人账号设置', value: 'user' },
  { label: '成员与权限', value: 'roles' }
];
</script>

<template>
  <PageShell title="系统管理" subtitle="后台管理员账号、RBAC 角色与权限配置">
    <template #tabs>
      <el-segmented v-model="activeTab" :options="tabOptions" />
    </template>

    <div class="embedded-pane">
      <SystemUser v-if="activeTab === 'user'" />
      <SystemRoles v-else />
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
