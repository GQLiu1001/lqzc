<template>
  <div class="login-page">
    <!-- 左侧品牌视觉面板 -->
    <section class="brand-panel">
      <div class="brand-panel-inner">
        <div class="brand-header">
          <img src="/favicon.ico" alt="陶选" class="brand-logo" />
          <div>
            <div class="brand-title">陶选控制台</div>
            <div class="brand-en">TAOXUAN OPERATIONS CONSOLE</div>
          </div>
        </div>

        <div class="hero-copy">
          <h2>瓷砖商城与多仓履约<br />一体化运营后台</h2>
          <p>
            统一管理多仓库存与冲正流水、线上订单与派送调度、大促优惠券监控及智能工作台。
          </p>
        </div>

        <div class="feature-grid">
          <div class="feature-item">
            <div class="feature-dot"></div>
            <div>
              <div class="feature-title">仓储与库存账本</div>
              <div class="feature-desc">入库、调拨、出库追踪与日志冲正补偿</div>
            </div>
          </div>
          <div class="feature-item">
            <div class="feature-dot"></div>
            <div>
              <div class="feature-title">订单与派送履约</div>
              <div class="feature-desc">选品开单、库存预占、司机调度全链路</div>
            </div>
          </div>
          <div class="feature-item">
            <div class="feature-dot"></div>
            <div>
              <div class="feature-title">大促营销与运维</div>
              <div class="feature-desc">秒杀发券异常核对、AI 工作台与线程池治理</div>
            </div>
          </div>
        </div>
      </div>
    </section>

    <!-- 右侧表单区 -->
    <section class="form-panel">
      <div class="form-card">
        <div class="form-head">
          <h1>
            {{
              currentForm === 'login'
                ? '欢迎回来'
                : currentForm === 'register'
                  ? '创建管理员账号'
                  : '重置账号密码'
            }}
          </h1>
          <p class="form-sub">
            {{
              currentForm === 'login'
                ? '请使用管理员账号登录陶选后台管理系统'
                : currentForm === 'register'
                  ? '填写基本信息以注册新账号'
                  : '验证用户名与手机号后设置新密码'
            }}
          </p>
        </div>

        <!-- 模式切换 Tab -->
        <div class="mode-tabs">
          <button
            type="button"
            class="mode-tab"
            :class="{ active: currentForm === 'login' }"
            @click="currentForm = 'login'"
          >
            账号登录
          </button>
          <button
            type="button"
            class="mode-tab"
            :class="{ active: currentForm === 'register' }"
            @click="currentForm = 'register'"
          >
            注册账号
          </button>
          <button
            type="button"
            class="mode-tab"
            :class="{ active: currentForm === 'forgot' }"
            @click="currentForm = 'forgot'"
          >
            找回密码
          </button>
        </div>

        <!-- 登录表单 -->
        <form v-if="currentForm === 'login'" class="auth-form" @submit.prevent="handleLogin">
          <div class="demo-banner">
            <div class="demo-meta">
              <span class="demo-tag">测试账号</span>
              <span class="demo-cred">player / 123123</span>
            </div>
            <button type="button" class="demo-fill-btn" @click="fillDemoAccount">
              一键填入
            </button>
          </div>

          <div class="field">
            <label>用户名</label>
            <input
              v-model="loginForm.username"
              type="text"
              placeholder="请输入用户名"
              autocomplete="username"
              required
            />
          </div>
          <div class="field">
            <label>密码</label>
            <input
              v-model="loginForm.password"
              type="password"
              placeholder="请输入登录密码"
              autocomplete="current-password"
              required
            />
          </div>

          <button type="submit" class="submit-btn" :disabled="submitting">
            {{ submitting ? '登录中...' : '立即登录' }}
          </button>
        </form>

        <!-- 注册表单 -->
        <form v-else-if="currentForm === 'register'" class="auth-form" @submit.prevent="handleRegister">
          <div class="field">
            <label>用户名</label>
            <input
              v-model="registerForm.username"
              type="text"
              placeholder="请输入用户名"
              required
            />
          </div>
          <div class="field">
            <label>登录密码</label>
            <input
              v-model="registerForm.password"
              type="password"
              placeholder="至少 6 位字符"
              required
            />
          </div>
          <div class="field">
            <label>手机号码</label>
            <input
              v-model="registerForm.phone"
              type="tel"
              placeholder="请输入 11 位手机号"
              maxlength="11"
              required
            />
          </div>

          <button type="submit" class="submit-btn" :disabled="submitting">
            {{ submitting ? '提交中...' : '完成注册' }}
          </button>
        </form>

        <!-- 重置密码表单 -->
        <form v-else class="auth-form" @submit.prevent="handleResetPassword">
          <div class="field">
            <label>用户名</label>
            <input
              v-model="resetForm.username"
              type="text"
              placeholder="请输入用户名"
              required
            />
          </div>
          <div class="field">
            <label>绑定手机号</label>
            <input
              v-model="resetForm.phone"
              type="tel"
              placeholder="请输入 11 位手机号"
              maxlength="11"
              required
            />
          </div>
          <div class="field">
            <label>新密码</label>
            <input
              v-model="resetForm.new_password"
              type="password"
              placeholder="至少 6 位新密码"
              required
            />
          </div>

          <button type="submit" class="submit-btn" :disabled="submitting">
            {{ submitting ? '提交中...' : '确认重置密码' }}
          </button>
        </form>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue';
import { useUserStore } from '@/stores/user';
import { loginService, registerService, resetPasswordService } from '@/api/auth';
import type { LoginRequest, RegisterRequest, ResetPasswordRequest } from '@/types/interfaces';
import router from '@/router';
import { ElMessage } from 'element-plus';

const currentForm = ref<'login' | 'register' | 'forgot'>('login');
const submitting = ref(false);

const loginForm = ref<LoginRequest>({
  username: '',
  password: ''
});

const registerForm = ref<RegisterRequest>({
  username: '',
  password: '',
  phone: ''
});

const resetForm = ref<ResetPasswordRequest>({
  username: '',
  phone: '',
  new_password: ''
});

const userStore = useUserStore();

const fillDemoAccount = () => {
  loginForm.value.username = 'player';
  loginForm.value.password = '123123';
};

const handleLogin = async () => {
  if (!loginForm.value.username) {
    ElMessage.error('用户名不能为空');
    return;
  }
  if (!loginForm.value.password) {
    ElMessage.error('密码不能为空');
    return;
  }

  submitting.value = true;
  try {
    const response = await loginService(loginForm.value);
    const apiResponse = (response as any).data;

    if (apiResponse.code === 200) {
      const userData = apiResponse.data;
      if (!userData) {
        throw new Error('用户信息未返回');
      }
      userStore.setUserInfo(userData);
      if ((userData as any).token) {
        localStorage.setItem('satoken', (userData as any).token);
      }
      ElMessage.success('登录成功');
      await router.push('/dashboard');
    } else {
      throw new Error(apiResponse.message || '登录失败');
    }
  } catch (error) {
    console.error('登录失败:', error);
    const errorMsg =
      (error as any).response?.data?.message ||
      (error as Error).message ||
      '登录失败，请检查用户名或密码';
    ElMessage.error(errorMsg);
  } finally {
    submitting.value = false;
  }
};

const handleRegister = async () => {
  if (!registerForm.value.username) {
    ElMessage.error('用户名是必填项');
    return;
  }
  if (!registerForm.value.password || registerForm.value.password.length < 6) {
    ElMessage.error('密码长度需至少 6 位');
    return;
  }
  const phoneRegex = /^1[3-9]\d{9}$/;
  if (!registerForm.value.phone || !phoneRegex.test(registerForm.value.phone)) {
    ElMessage.error('请输入有效的 11 位手机号码');
    return;
  }

  submitting.value = true;
  try {
    await registerService(registerForm.value);
    ElMessage.success('注册成功，请登录');
    currentForm.value = 'login';
    registerForm.value = { username: '', password: '', phone: '' };
  } catch (error: any) {
    console.error('注册失败:', error);
    const errorMsg =
      error.response?.data?.message || (error as Error).message || '注册失败，请稍后重试';
    ElMessage.error(errorMsg);
  } finally {
    submitting.value = false;
  }
};

const handleResetPassword = async () => {
  if (!resetForm.value.username) {
    ElMessage.error('用户名是必填项');
    return;
  }
  if (!resetForm.value.phone) {
    ElMessage.error('手机号是必填项');
    return;
  }
  if (!resetForm.value.new_password || resetForm.value.new_password.length < 6) {
    ElMessage.error('新密码长度需至少 6 位');
    return;
  }

  submitting.value = true;
  try {
    await resetPasswordService(resetForm.value);
    ElMessage.success('密码重置成功，请登录');
    currentForm.value = 'login';
    resetForm.value = { username: '', phone: '', new_password: '' };
  } catch (error: any) {
    console.error('重置密码失败:', error);
    const errorMsg = error.response?.data?.message || error.message || '重置密码失败，请稍后重试';
    ElMessage.error(errorMsg);
  } finally {
    submitting.value = false;
  }
};
</script>

<style scoped>
.login-page {
  min-height: 100vh;
  width: 100%;
  display: grid;
  grid-template-columns: 1.05fr 1fr;
  background-color: var(--bg-canvas);
}

.brand-panel {
  background: radial-gradient(circle at 20% 20%, #1e3a8a 0%, #0f172a 58%, #020617 100%);
  color: #f8fafc;
  padding: 48px 56px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.brand-panel-inner {
  max-width: 460px;
  width: 100%;
}

.brand-header {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 48px;
}

.brand-logo {
  width: 42px;
  height: 42px;
  border-radius: 12px;
  object-fit: cover;
  display: block;
  flex-shrink: 0;
  box-shadow: 0 8px 20px rgba(15, 23, 42, 0.35);
}

.brand-title {
  font-size: 18px;
  font-weight: 700;
  letter-spacing: -0.01em;
}

.brand-en {
  font-size: 11px;
  letter-spacing: 0.1em;
  color: #94a3b8;
  margin-top: 2px;
}

.hero-copy h2 {
  font-size: 32px;
  line-height: 1.3;
  font-weight: 700;
  margin: 0 0 16px;
  letter-spacing: -0.02em;
}

.hero-copy p {
  font-size: 14.5px;
  line-height: 1.7;
  color: #cbd5e1;
  margin: 0 0 36px;
}

.feature-grid {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.feature-item {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 14px 16px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.08);
}

.feature-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #60a5fa;
  margin-top: 6px;
  flex-shrink: 0;
  box-shadow: 0 0 0 4px rgba(96, 165, 250, 0.2);
}

.feature-title {
  font-size: 14px;
  font-weight: 600;
  color: #f8fafc;
}

.feature-desc {
  font-size: 12.5px;
  color: #94a3b8;
  margin-top: 3px;
}

.form-panel {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 32px 24px;
  background: var(--bg-canvas);
}

.form-card {
  width: 100%;
  max-width: 410px;
  background: var(--bg-surface);
  border: 1px solid var(--border-color);
  border-radius: 18px;
  padding: 36px 32px;
  box-shadow: var(--shadow-md);
}

.form-head h1 {
  margin: 0 0 6px;
  font-size: 24px;
  font-weight: 700;
  color: var(--text-primary);
  letter-spacing: -0.02em;
}

.form-sub {
  margin: 0 0 22px;
  font-size: 13.5px;
  color: var(--text-muted);
}

.mode-tabs {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 4px;
  padding: 4px;
  border-radius: 10px;
  background: var(--bg-subtle);
  margin-bottom: 22px;
}

.mode-tab {
  border: none;
  background: transparent;
  padding: 8px 0;
  border-radius: 7px;
  font-size: 13px;
  font-weight: 500;
  color: var(--text-secondary);
  cursor: pointer;
  transition: all 0.16s ease;
}

.mode-tab.active {
  background: var(--bg-surface);
  color: var(--text-primary);
  font-weight: 600;
  box-shadow: var(--shadow-xs);
}

.demo-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--brand-primary-soft);
  border: 1px solid #dbeafe;
  margin-bottom: 18px;
}

.demo-meta {
  display: flex;
  align-items: center;
  gap: 8px;
}

.demo-tag {
  font-size: 11px;
  font-weight: 600;
  padding: 2px 7px;
  border-radius: 999px;
  background: #2563eb;
  color: #ffffff;
}

.demo-cred {
  font-size: 13px;
  font-weight: 600;
  color: #1e40af;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}

.demo-fill-btn {
  border: 1px solid #93c5fd;
  background: #ffffff;
  color: #2563eb;
  font-size: 12px;
  font-weight: 600;
  padding: 4px 10px;
  border-radius: 6px;
  cursor: pointer;
  transition: all 0.15s ease;
}

.demo-fill-btn:hover {
  background: #2563eb;
  color: #ffffff;
  border-color: #2563eb;
}

.auth-form {
  display: flex;
  flex-direction: column;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-bottom: 16px;
}

.field label {
  font-size: 13px;
  font-weight: 500;
  color: var(--text-secondary);
}

.field input {
  height: 42px;
  padding: 0 14px;
  border-radius: 9px;
  border: 1px solid var(--border-color);
  background: var(--bg-surface);
  color: var(--text-primary);
  font-size: 14px;
  outline: none;
  transition: all 0.15s ease;
}

.field input:focus {
  border-color: var(--brand-primary);
  box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.14);
}

.submit-btn {
  margin-top: 6px;
  height: 44px;
  border: none;
  border-radius: 10px;
  background: var(--brand-primary);
  color: #ffffff;
  font-size: 14.5px;
  font-weight: 600;
  cursor: pointer;
  transition: all 0.16s ease;
  box-shadow: 0 4px 12px rgba(37, 99, 235, 0.25);
}

.submit-btn:hover:not(:disabled) {
  background: var(--brand-primary-hover);
}

.submit-btn:disabled {
  opacity: 0.65;
  cursor: not-allowed;
}

@media (max-width: 900px) {
  .login-page {
    grid-template-columns: 1fr;
  }
  .brand-panel {
    display: none;
  }
}
</style>
