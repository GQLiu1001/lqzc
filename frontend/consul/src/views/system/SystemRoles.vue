<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { Refresh, Search } from '@element-plus/icons-vue';
import { deleteUser, getUsers } from '@/api/user';
import type { PaginationParams, UserListItem } from '@/types/interfaces';
import { useUserStore } from '@/stores/user';

const userStore = useUserStore();
const currentUser = computed(() => userStore.getUserInfo());
const hasDeletePermission = computed(() => currentUser.value?.role_id === 1);

const loading = ref(false);
const userList = ref<UserListItem[]>([]);
const keyword = ref('');
const page = ref(1);
const size = ref(12);
const total = ref(0);

const filteredUsers = computed(() => {
  const kw = keyword.value.trim().toLowerCase();
  if (!kw) return userList.value;
  return userList.value.filter(
    (u) => u.username?.toLowerCase().includes(kw) || u.phone?.includes(kw)
  );
});

const fetchUserList = async () => {
  loading.value = true;
  try {
    const params: PaginationParams = {
      current: page.value,
      size: size.value
    };
    const result = await getUsers(params);
    if (result.data.code === 200 && result.data.data?.records) {
      userList.value = result.data.data.records;
      total.value = result.data.data.total || 0;
    } else {
      userList.value = [];
      total.value = 0;
    }
  } catch (error) {
    console.error('获取成员列表失败:', error);
    ElMessage.error('获取成员列表失败');
  } finally {
    loading.value = false;
  }
};

const handleDelete = async (row: UserListItem) => {
  if (!hasDeletePermission.value) {
    ElMessage.error('无权限执行删除操作');
    return;
  }
  if (row.id === currentUser.value?.id) {
    ElMessage.warning('不能删除当前正在登录的账号');
    return;
  }

  try {
    await ElMessageBox.confirm(`确定要删除成员「${row.username}」吗？此操作不可恢复。`, '删除确认', {
      confirmButtonText: '确认删除',
      cancelButtonText: '取消',
      type: 'warning'
    });
    const response = await deleteUser(row.id);
    if (response.data.code === 200) {
      ElMessage.success('删除成功');
      await fetchUserList();
    } else {
      throw new Error(response.data.message || '删除失败');
    }
  } catch (error: any) {
    if (error !== 'cancel') {
      ElMessage.error(error.message || '删除成员失败');
    }
  }
};

onMounted(fetchUserList);
</script>

<template>
  <div class="roles-view">
    <div class="roles-toolbar">
      <div class="toolbar-left">
        <el-input
          v-model="keyword"
          placeholder="搜索用户名或手机号"
          clearable
          style="width: 220px"
        >
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>
        <span class="member-count">共 {{ total }} 位后台成员</span>
      </div>
      <el-button @click="fetchUserList">
        <el-icon><Refresh /></el-icon>
        <span>刷新</span>
      </el-button>
    </div>

    <div class="roles-table-wrap">
      <el-table :data="filteredUsers" v-loading="loading" height="100%" stripe style="width: 100%">
        <el-table-column prop="id" label="ID" width="80" align="center" />
        <el-table-column label="成员账号" min-width="180">
          <template #default="{ row }">
            <div class="user-cell">
              <span class="mini-avatar">{{ (row.username || 'U').slice(0, 1).toUpperCase() }}</span>
              <span class="user-name">{{ row.username }}</span>
              <el-tag v-if="row.id === currentUser?.id" size="small" type="success" effect="plain">
                当前登录
              </el-tag>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="phone" label="手机号" min-width="150" />
        <el-table-column label="角色权限" width="140" align="center">
          <template #default="{ row }">
            <el-tag size="small" :type="row.role_id === 1 ? 'primary' : 'info'">
              {{ row.role_id === 1 ? '超级管理员' : `运营角色 #${row.role_id ?? '-'}` }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column v-if="hasDeletePermission" label="操作" width="120" fixed="right" align="right">
          <template #default="{ row }">
            <el-button
              link
              type="danger"
              size="small"
              :disabled="row.id === currentUser?.id"
              @click="handleDelete(row)"
            >
              删除
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <div class="roles-footer">
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="size"
        :total="total"
        :page-sizes="[12, 20, 50]"
        layout="total, sizes, prev, pager, next"
        background
        small
        @current-change="fetchUserList"
        @size-change="fetchUserList"
      />
    </div>
  </div>
</template>

<style scoped>
.roles-view {
  flex: 1;
  min-height: 0;
  height: 100%;
  display: flex;
  flex-direction: column;
  gap: clamp(8px, 1.1vh, 12px);
}

.roles-toolbar {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: clamp(8px, 1vh, 11px) clamp(10px, 1.2vw, 14px);
  background: var(--bg-canvas);
  border: 1px solid var(--border-subtle);
  border-radius: 10px;
}

.toolbar-left {
  display: flex;
  align-items: center;
  gap: 12px;
}

.member-count {
  font-size: 12.5px;
  color: var(--text-muted);
}

.roles-table-wrap {
  flex: 1;
  min-height: 0;
  overflow: hidden;
}

.user-cell {
  display: flex;
  align-items: center;
  gap: 8px;
}

.mini-avatar {
  width: 26px;
  height: 26px;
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

.user-name {
  font-weight: 600;
  color: var(--text-primary);
}

.roles-footer {
  flex-shrink: 0;
  display: flex;
  justify-content: flex-end;
}
</style>
