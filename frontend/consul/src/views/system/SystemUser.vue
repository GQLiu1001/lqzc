<template>
  <div class="profile-layout">
    <!-- 左侧个人身份卡 -->
    <aside class="profile-aside">
      <div class="avatar-ring">
        <el-avatar v-if="currentUser?.avatar" :size="68" :src="currentUser.avatar" />
        <div v-else class="avatar-text">{{ userInitial }}</div>
      </div>
      <div class="profile-name">{{ currentUser?.username || '管理员' }}</div>
      <el-tag size="small" :type="currentUser?.role_id === 1 ? 'primary' : 'info'" effect="light">
        {{ currentUser?.role_id === 1 ? '系统管理员' : '普通员工' }}
      </el-tag>

      <div class="profile-meta">
        <div class="meta-row">
          <span class="meta-label">用户 ID</span>
          <span class="meta-val">#{{ currentUser?.id ?? '-' }}</span>
        </div>
        <div class="meta-row">
          <span class="meta-label">绑定手机</span>
          <span class="meta-val">{{ currentUser?.phone || '未绑定' }}</span>
        </div>
        <div class="meta-row">
          <span class="meta-label">登录状态</span>
          <span class="meta-val status-ok">已认证在线</span>
        </div>
      </div>
    </aside>

    <!-- 右侧资料与安全表单 -->
    <section class="profile-main">
      <el-form :model="userForm" label-position="top" class="settings-form">
        <div class="form-block">
          <div class="block-title">基本资料</div>
          <div class="field-grid">
            <el-form-item label="用户名" required>
              <el-input v-model="userForm.username" placeholder="请输入用户名" />
            </el-form-item>
            <el-form-item label="绑定手机号" required>
              <el-input v-model="userForm.phone" placeholder="请输入 11 位手机号" maxlength="11" />
            </el-form-item>
          </div>
        </div>

        <div class="form-block">
          <div class="block-title">
            <span>安全密码</span>
            <span class="block-hint">如无需修改密码，以下三项留空即可</span>
          </div>
          <div class="field-grid three">
            <el-form-item label="当前密码">
              <el-input
                v-model="userForm.oldPassword"
                type="password"
                placeholder="修改密码时必填"
                show-password
              />
            </el-form-item>
            <el-form-item label="新密码">
              <el-input
                v-model="userForm.password"
                type="password"
                placeholder="至少 6 位字符"
                show-password
              />
            </el-form-item>
            <el-form-item label="确认新密码">
              <el-input
                v-model="userForm.confirmPassword"
                type="password"
                placeholder="再次输入新密码"
                show-password
              />
            </el-form-item>
          </div>
        </div>

        <div class="form-actions">
          <el-button @click="resetForm">重置</el-button>
          <el-button type="primary" :loading="submitting" @click="submitUserInfo">保存修改</el-button>
        </div>
      </el-form>
    </section>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue';
import { ElMessage } from 'element-plus';
import { useUserStore } from '@/stores/user';
import { updateUser } from '@/api/user';
import router from '@/router';

const userStore = useUserStore();
const currentUser = computed(() => userStore.getUserInfo());
const submitting = ref(false);

if (!currentUser.value) {
  ElMessage.error('未登录，请先登录');
  router.push('/login');
}

const userInitial = computed(() => (currentUser.value?.username || 'A').slice(0, 1).toUpperCase());

const userForm = ref({
  username: currentUser.value?.username || '',
  phone: currentUser.value?.phone || '',
  oldPassword: '',
  password: '',
  confirmPassword: ''
});

const submitUserInfo = async () => {
  if (!userForm.value.username.trim()) {
    ElMessage.error('用户名不能为空');
    return;
  }

  const phoneRegex = /^1[3-9]\d{9}$/;
  if (!userForm.value.phone || !phoneRegex.test(userForm.value.phone)) {
    ElMessage.error('请输入有效的 11 位手机号码');
    return;
  }

  if (userForm.value.oldPassword || userForm.value.password || userForm.value.confirmPassword) {
    if (!userForm.value.oldPassword) {
      ElMessage.error('请输入当前密码');
      return;
    }
    if (!userForm.value.password || userForm.value.password.length < 6) {
      ElMessage.error('新密码长度需至少 6 位');
      return;
    }
    if (userForm.value.password !== userForm.value.confirmPassword) {
      ElMessage.error('两次输入的新密码不一致');
      return;
    }
  }

  submitting.value = true;
  try {
    const submitData: {
      username: string;
      phone: string;
      password?: string;
      new_password?: string;
    } = {
      username: userForm.value.username.trim(),
      phone: userForm.value.phone.trim()
    };

    if (userForm.value.password) {
      submitData.password = userForm.value.oldPassword;
      submitData.new_password = userForm.value.password;
    }

    const response = await updateUser(submitData);
    if (response.data.code === 200) {
      userStore.setUserInfo({
        ...currentUser.value!,
        username: submitData.username,
        phone: submitData.phone,
        avatar: currentUser.value?.avatar || ''
      });
      ElMessage.success('个人资料已更新');
      if (userForm.value.password) {
        userForm.value.oldPassword = '';
        userForm.value.password = '';
        userForm.value.confirmPassword = '';
      }
    } else {
      throw new Error(response.data.message || '更新失败');
    }
  } catch (error: any) {
    console.error('更新用户信息失败:', error);
    ElMessage.error(`更新失败: ${error.message || '请稍后重试'}`);
  } finally {
    submitting.value = false;
  }
};

const resetForm = () => {
  userForm.value = {
    username: currentUser.value?.username || '',
    phone: currentUser.value?.phone || '',
    oldPassword: '',
    password: '',
    confirmPassword: ''
  };
};
</script>

<style scoped>
.profile-layout {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: 280px 1fr;
  gap: clamp(14px, 1.6vw, 20px);
  align-items: start;
}

.profile-aside {
  background: var(--bg-canvas);
  border: 1px solid var(--border-color);
  border-radius: 12px;
  padding: clamp(18px, 2.2vh, 24px) 18px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
}

.avatar-ring {
  padding: 4px;
  border-radius: 50%;
  border: 2px solid #dbeafe;
  background: #ffffff;
}

.avatar-text {
  width: 68px;
  height: 68px;
  border-radius: 50%;
  background: linear-gradient(135deg, #2563eb 0%, #4f46e5 100%);
  color: #ffffff;
  font-size: 26px;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
}

.profile-name {
  margin-top: 4px;
  font-size: 17px;
  font-weight: 700;
  color: var(--text-primary);
}

.profile-meta {
  width: 100%;
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px solid var(--border-color);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.meta-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13px;
}

.meta-label {
  color: var(--text-muted);
}

.meta-val {
  font-weight: 600;
  color: var(--text-primary);
  font-variant-numeric: tabular-nums;
}

.status-ok {
  color: var(--success);
}

.profile-main {
  background: var(--bg-surface);
  border: 1px solid var(--border-color);
  border-radius: 12px;
  padding: clamp(16px, 2vh, 22px);
}

.settings-form {
  display: flex;
  flex-direction: column;
  gap: clamp(12px, 1.8vh, 20px);
}

.form-block {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.block-title {
  display: flex;
  align-items: baseline;
  gap: 10px;
  font-size: 14.5px;
  font-weight: 600;
  color: var(--text-primary);
  padding-bottom: 8px;
  border-bottom: 1px solid var(--border-subtle);
}

.block-hint {
  font-size: 12px;
  font-weight: 400;
  color: var(--text-muted);
}

.field-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 0 16px;
}

.field-grid.three {
  grid-template-columns: repeat(3, 1fr);
}

.form-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  padding-top: 6px;
  border-top: 1px solid var(--border-subtle);
}

@media (max-width: 960px) {
  .profile-layout {
    grid-template-columns: 1fr;
  }
  .field-grid,
  .field-grid.three {
    grid-template-columns: 1fr;
  }
}
</style>
