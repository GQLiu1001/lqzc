<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { useRoute } from 'vue-router';
import router from '@/router';
import {
  Box,
  Cpu,
  DataAnalysis,
  Document,
  DocumentCopy,
  Expand,
  Fold,
  Goods,
  House,
  Lock,
  Monitor,
  OfficeBuilding,
  Search,
  Service,
  Setting,
  SwitchButton,
  Tickets,
  Upload,
  User,
  Van,
  Warning
} from '@element-plus/icons-vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { useUserStore } from '@/stores/user';
import { logoutService } from '@/api/auth';

const route = useRoute();
const userStore = useUserStore();
const currentUser = userStore.getUserInfo();

if (!currentUser) {
  ElMessage.error('未登录，请先登录');
  router.push('/login');
}

const isCollapse = ref(false);
const agentEnabled = ref(false);
const currentTime = ref('');
let timer: ReturnType<typeof setInterval> | null = null;

const updateClock = () => {
  const now = new Date();
  currentTime.value = now.toLocaleTimeString('zh-CN', {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: false
  });
};

// 路由 -> 面包屑映射
const routeMetaMap: Record<string, { group: string; title: string }> = {
  '/dashboard/welcome': { group: '概览', title: '数据看板' },
  '/dashboard/ai/workbench': { group: '概览', title: 'AI 工作台' },
  '/dashboard/inventory/query': { group: '仓储与履约', title: '库存台账' },
  '/dashboard/inventory/ledger': { group: '仓储与履约', title: '库存流水' },
  '/dashboard/order/list': { group: '仓储与履约', title: '订单中心' },
  '/dashboard/fulfillment': { group: '仓储与履约', title: '选品与派送' },
  '/dashboard/customer/list': { group: '客户与运营', title: '客户管理' },
  '/dashboard/marketing': { group: '客户与运营', title: '营销中心' },
  '/dashboard/system': { group: '系统', title: '系统管理' }
};

const breadcrumb = computed(() => {
  const exact = routeMetaMap[route.path];
  if (exact) return exact;
  if (route.path.startsWith('/dashboard/customer/detail')) {
    return { group: '客户与营销', title: '客户详情' };
  }
  if (route.path.startsWith('/dashboard/order/aftersales')) {
    return { group: '订单与履约', title: '订单售后' };
  }
  return { group: '控制台', title: '工作区' };
});

const userInitial = computed(() => {
  const name = userStore.getUserInfo()?.username || 'A';
  return name.slice(0, 1).toUpperCase();
});

const openFlexPoolConsole = () => {
  const isLocalDevPort = ['5173', '8080', '3000'].includes(window.location.port);
  const backendOrigin =
    import.meta.env.VITE_BACKEND_ORIGIN ||
    (isLocalDevPort
      ? `${window.location.protocol}//${window.location.hostname}:8001`
      : window.location.origin);
  window.open(`${backendOrigin}/flexpool/index.html`, '_blank', 'noopener,noreferrer');
};

const handleLogout = () => {
  ElMessageBox.confirm('确定要退出当前账号吗？', '退出登录', {
    confirmButtonText: '确定退出',
    cancelButtonText: '取消',
    type: 'warning'
  })
    .then(async () => {
      try {
        await logoutService();
      } catch (error) {
        console.warn('清理服务器端 token 失败:', error);
      }
      userStore.clearUserInfo();
      localStorage.clear();
      sessionStorage.clear();
      ElMessage.success('已安全退出登录');
      router.push('/login');
    })
    .catch(() => {
      // 用户取消
    });
};

onMounted(() => {
  updateClock();
  timer = setInterval(updateClock, 1000);
  fetch('/api/agent/status')
    .then((r) => (r.ok ? r.json() : null))
    .then((json) => {
      if (json?.data?.enabled === true) {
        agentEnabled.value = true;
      }
    })
    .catch(() => {});
});

onUnmounted(() => {
  if (timer) {
    clearInterval(timer);
    timer = null;
  }
});
</script>

<template>
  <div class="app-shell">
    <!-- 左侧固定高度侧边栏：独立滚动，展开二级菜单不会撑高整个页面 -->
    <aside class="sidebar" :class="{ collapsed: isCollapse }">
      <div class="brand" @click="router.push('/dashboard/welcome')">
        <img src="/favicon.ico" alt="陶选" class="brand-logo" />
        <div v-show="!isCollapse" class="brand-text">
          <div class="brand-name">陶选控制台</div>
          <div class="brand-sub">TAOXUAN ADMIN</div>
        </div>
      </div>

      <div class="sidebar-scroll">
        <el-menu
          router
          :default-active="route.path"
          :collapse="isCollapse"
          :collapse-transition="false"
          class="side-menu"
        >
          <div v-show="!isCollapse" class="menu-section-label">概览</div>
          <el-menu-item index="/dashboard/welcome">
            <el-icon><DataAnalysis /></el-icon>
            <template #title>数据看板</template>
          </el-menu-item>
          <el-menu-item v-if="agentEnabled" index="/dashboard/ai/workbench">
            <el-icon><Service /></el-icon>
            <template #title>AI 工作台</template>
          </el-menu-item>

          <div v-show="!isCollapse" class="menu-section-label">仓储与履约</div>
          <el-menu-item index="/dashboard/inventory/query">
            <el-icon><Box /></el-icon>
            <template #title>库存台账</template>
          </el-menu-item>
          <el-menu-item index="/dashboard/inventory/ledger">
            <el-icon><DocumentCopy /></el-icon>
            <template #title>库存流水</template>
          </el-menu-item>
          <el-menu-item index="/dashboard/order/list">
            <el-icon><Document /></el-icon>
            <template #title>订单中心</template>
          </el-menu-item>
          <el-menu-item index="/dashboard/fulfillment">
            <el-icon><Van /></el-icon>
            <template #title>选品与派送</template>
          </el-menu-item>

          <div v-show="!isCollapse" class="menu-section-label">客户与运营</div>
          <el-menu-item index="/dashboard/customer/list">
            <el-icon><User /></el-icon>
            <template #title>客户管理</template>
          </el-menu-item>
          <el-menu-item index="/dashboard/marketing">
            <el-icon><Tickets /></el-icon>
            <template #title>营销中心</template>
          </el-menu-item>
          <el-menu-item index="/dashboard/system">
            <el-icon><Setting /></el-icon>
            <template #title>系统管理</template>
          </el-menu-item>
        </el-menu>
      </div>

      <div class="sidebar-footer">
        <button class="pool-entry" type="button" @click="openFlexPoolConsole" :title="isCollapse ? 'FlexPool 线程池监控' : ''">
          <el-icon><Cpu /></el-icon>
          <span v-show="!isCollapse">FlexPool 监控</span>
        </button>
      </div>
    </aside>

    <!-- 右侧主工作区：顶部吸顶 Header + 独立滚动内容区 -->
    <div class="workspace">
      <header class="topbar">
        <div class="topbar-left">
          <button
            type="button"
            class="icon-btn"
            @click="isCollapse = !isCollapse"
            :title="isCollapse ? '展开侧边栏' : '收起侧边栏'"
          >
            <el-icon><Expand v-if="isCollapse" /><Fold v-else /></el-icon>
          </button>

          <div class="breadcrumb">
            <span class="crumb-group">{{ breadcrumb.group }}</span>
            <span class="crumb-sep">/</span>
            <span class="crumb-current">{{ breadcrumb.title }}</span>
          </div>
        </div>

        <div class="topbar-right">
          <div class="clock-pill">
            <span class="live-dot"></span>
            <span>{{ currentTime }}</span>
          </div>

          <el-dropdown trigger="click">
            <div class="user-trigger">
              <el-avatar
                v-if="userStore.getUserInfo()?.avatar"
                :size="30"
                :src="userStore.getUserInfo()?.avatar"
              />
              <div v-else class="avatar-fallback">{{ userInitial }}</div>
              <span class="username">{{ userStore.getUserInfo()?.username || '管理员' }}</span>
            </div>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item @click="router.push('/dashboard/system/user')">
                  <el-icon><User /></el-icon>
                  <span>用户管理</span>
                </el-dropdown-item>
                <el-dropdown-item divided @click="handleLogout">
                  <el-icon><SwitchButton /></el-icon>
                  <span>退出登录</span>
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>

      <main class="main-scroll">
        <div class="page-surface">
          <RouterView />
        </div>
      </main>
    </div>
  </div>
</template>

<style scoped>
/* 锁定 100vh，彻底消除展开二级菜单撑高页面留白的布局 bug */
.app-shell {
  display: flex;
  width: 100vw;
  height: 100vh;
  overflow: hidden;
  background-color: var(--bg-canvas);
}

/* 左侧边栏 */
.sidebar {
  width: 232px;
  height: 100vh;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  background-color: var(--bg-sidebar);
  border-right: 1px solid var(--border-color);
  transition: width 0.22s ease;
  z-index: 20;
}

.sidebar.collapsed {
  width: 68px;
}

.brand {
  height: 56px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 16px;
  border-bottom: 1px solid var(--border-subtle);
  cursor: pointer;
  user-select: none;
}

.sidebar.collapsed .brand {
  justify-content: center;
  padding: 0;
}

.brand-logo {
  width: 34px;
  height: 34px;
  border-radius: 9px;
  object-fit: cover;
  display: block;
  flex-shrink: 0;
  box-shadow: 0 2px 8px rgba(15, 23, 42, 0.12);
}

.brand-text {
  min-width: 0;
  line-height: 1.2;
}

.brand-name {
  font-size: 15px;
  font-weight: 700;
  color: var(--text-primary);
  letter-spacing: -0.01em;
}

.brand-sub {
  font-size: 10px;
  font-weight: 600;
  color: var(--text-muted);
  letter-spacing: 0.08em;
  margin-top: 2px;
}

.sidebar-scroll {
  flex: 1;
  overflow-y: auto;
  overflow-x: hidden;
  scrollbar-gutter: stable;
  padding: 8px 8px;
}

.menu-section-label {
  padding: 10px 12px 4px;
  font-size: 11px;
  font-weight: 600;
  color: #94a3b8;
  letter-spacing: 0.05em;
  user-select: none;
}

.side-menu {
  border-right: none !important;
  background: transparent !important;
}

.side-menu :deep(.el-menu--inline) {
  padding: 0 !important;
  margin: 0 !important;
  background: transparent !important;
}

.side-menu :deep(.el-menu-item),
.side-menu :deep(.el-sub-menu__title) {
  height: 38px;
  line-height: 38px;
  margin: 0;
  border-radius: 8px;
  color: var(--text-secondary);
  font-size: 13.5px;
  font-weight: 500;
}

.side-menu :deep(.el-menu-item:hover),
.side-menu :deep(.el-sub-menu__title:hover) {
  background-color: var(--bg-subtle) !important;
  color: var(--text-primary);
}

.side-menu :deep(.el-menu-item.is-active) {
  background-color: var(--brand-primary-soft) !important;
  color: var(--brand-primary) !important;
  font-weight: 600;
}

.side-menu :deep(.el-sub-menu .el-menu-item) {
  height: 34px;
  line-height: 34px;
  margin: 0;
  font-size: 13px;
  padding-left: 42px !important;
}

.sidebar-footer {
  padding: 10px 12px;
  border-top: 1px solid var(--border-subtle);
  flex-shrink: 0;
}

.pool-entry {
  width: 100%;
  height: 36px;
  border: 1px solid var(--border-color);
  background: var(--bg-canvas);
  color: var(--text-secondary);
  border-radius: 8px;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  transition: all 0.16s ease;
}

.pool-entry:hover {
  border-color: #bfdbfe;
  background: var(--brand-primary-soft);
  color: var(--brand-primary);
}

/* 右侧工作区 */
.workspace {
  flex: 1;
  min-width: 0;
  height: 100vh;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.topbar {
  height: 56px;
  flex-shrink: 0;
  background: rgba(255, 255, 255, 0.9);
  backdrop-filter: blur(8px);
  border-bottom: 1px solid var(--border-color);
  padding: 0 24px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 14px;
  min-width: 0;
}

.icon-btn {
  width: 34px;
  height: 34px;
  border-radius: 8px;
  border: 1px solid transparent;
  background: transparent;
  color: var(--text-secondary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 18px;
  cursor: pointer;
  transition: all 0.15s ease;
}

.icon-btn:hover {
  background: var(--bg-subtle);
  color: var(--text-primary);
}

.breadcrumb {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13.5px;
  white-space: nowrap;
}

.crumb-group {
  color: var(--text-muted);
}

.crumb-sep {
  color: #cbd5e1;
}

.crumb-current {
  color: var(--text-primary);
  font-weight: 600;
}

.topbar-right {
  display: flex;
  align-items: center;
  gap: 14px;
}

.clock-pill {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 5px 11px;
  border-radius: 999px;
  background: var(--bg-subtle);
  color: var(--text-secondary);
  font-size: 12.5px;
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}

.live-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--success);
  box-shadow: 0 0 0 3px var(--success-soft);
}

.user-trigger {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 4px 10px 4px 5px;
  border-radius: 999px;
  border: 1px solid var(--border-color);
  background: var(--bg-surface);
  cursor: pointer;
  transition: all 0.15s ease;
}

.user-trigger:hover {
  background: var(--bg-subtle);
  border-color: #cbd5e1;
}

.avatar-fallback {
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: var(--brand-primary-soft);
  color: var(--brand-primary);
  font-size: 12px;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
}

.username {
  font-size: 13px;
  font-weight: 500;
  color: var(--text-primary);
}

/* 主内容区：使用 clamp() 紧凑适配单屏视口，不产生多余留白和滚动条 */
.main-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overflow-x: hidden;
  padding: clamp(10px, 1.4vh, 16px) clamp(12px, 1.6vw, 20px);
  display: flex;
  flex-direction: column;
}

.page-surface {
  width: 100%;
  max-width: 1600px;
  margin: 0 auto;
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  background: var(--bg-surface);
  border: 1px solid var(--border-color);
  border-radius: var(--radius-lg);
  padding: clamp(12px, 1.6vh, 18px) clamp(14px, 1.6vw, 20px);
  box-shadow: var(--shadow-xs);
}
</style>
