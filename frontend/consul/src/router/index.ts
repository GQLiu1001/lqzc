import { createRouter, createWebHistory } from 'vue-router';
import LoginView from '@/views/Login.vue';

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    { path: '/', redirect: '/login' },
    { path: '/login', name: 'login', component: LoginView },
    {
      path: '/dashboard',
      name: 'dashboard',
      component: () => import('@/views/Dashboard.vue'),
      redirect: '/dashboard/welcome',
      children: [
        // 核心 9 大工作区
        {
          path: 'welcome',
          name: 'welcome',
          component: () => import('@/views/Welcome.vue')
        },
        {
          path: 'ai/workbench',
          name: 'ai-workbench',
          component: () => import('@/views/ai/AiWorkbench.vue')
        },
        {
          path: 'inventory/query',
          name: 'inventory-query',
          component: () => import('@/views/inventory/InventoryCenter.vue')
        },
        {
          path: 'inventory/ledger',
          name: 'inventory-ledger',
          component: () => import('@/views/inventory/InventoryLedger.vue')
        },
        {
          path: 'order/list',
          name: 'order-list',
          component: () => import('@/views/order/OrderCenter.vue')
        },
        {
          path: 'fulfillment',
          name: 'fulfillment',
          component: () => import('@/views/order/FulfillmentCenter.vue')
        },
        {
          path: 'customer/list',
          name: 'customer-list',
          component: () => import('@/views/customer/CustomerList.vue')
        },
        {
          path: 'customer/detail/:id',
          name: 'customer-detail',
          component: () => import('@/views/customer/CustomerDetail.vue'),
          props: true
        },
        {
          path: 'marketing',
          name: 'marketing',
          component: () => import('@/views/marketing/MarketingCenter.vue')
        },
        {
          path: 'system',
          name: 'system',
          component: () => import('@/views/system/SystemCenter.vue')
        },
        {
          path: 'order/aftersales/:id?',
          name: 'order-aftersales',
          component: () => import('@/views/order/OrderAftersales.vue'),
          props: true
        },

        // 旧路由兼容重定向
        { path: 'warehouse/list', redirect: '/dashboard/inventory/query' },
        { path: 'inventory/inbound-post', redirect: '/dashboard/inventory/query' },
        { path: 'inventory/transfer-post', redirect: '/dashboard/inventory/query' },
        { path: 'inventory/inbound-list', redirect: '/dashboard/inventory/ledger' },
        { path: 'inventory/outbound', redirect: '/dashboard/inventory/ledger' },
        { path: 'inventory/transfer-list', redirect: '/dashboard/inventory/ledger' },
        { path: 'order/post', redirect: '/dashboard/order/list' },
        { path: 'selection/list', redirect: '/dashboard/fulfillment' },
        { path: 'order/delivery', redirect: '/dashboard/fulfillment' },
        { path: 'driver/approval', redirect: '/dashboard/fulfillment' },
        { path: 'coupon/list', redirect: '/dashboard/marketing' },
        { path: 'coupon/failures', redirect: '/dashboard/marketing' },
        { path: 'points/list', redirect: '/dashboard/marketing' },
        { path: 'member/level', redirect: '/dashboard/marketing' },
        { path: 'system/user', redirect: '/dashboard/system' },
        { path: 'system/roles', redirect: '/dashboard/system' }
      ]
    }
  ]
});

export default router;
