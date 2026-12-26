<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { ElMessage } from 'element-plus';
import { useUserStore } from '@/stores/user';

interface ToolStep {
  tool: string;
  mode?: string;
  parallel?: boolean;
  ok?: boolean;
  durationMs?: number;
  status: 'running' | 'done' | 'error';
}

interface PendingApproval {
  approval_id: string;
  tool: string;
  title: string;
  summary: string;
  risk_level: string;
  details: Record<string, unknown>;
}

interface ChatMessage {
  id: string;
  role: 'user' | 'assistant';
  content: string;
  createdAt: string;
  status?: 'streaming' | 'done' | 'waiting_approval' | 'error';
  steps?: ToolStep[];
}

interface AuthorizedTool {
  name: string;
  description: string;
  access_mode: string;
}

interface RunTrace {
  run_id: string;
  session_id: string;
  actor_role: string;
  user_query: string;
  status: string;
  steps: number;
  total_duration_ms: number;
  llm_duration_ms: number;
  tool_traces?: Array<{
    tool_name: string;
    access_mode: string;
    success: boolean;
    parallel: boolean;
    duration_ms: number;
  }>;
}

const userStore = useUserStore();
const inputValue = ref('');
const messages = ref<ChatMessage[]>([]);
const isSending = ref(false);
const decisionComment = ref('');
const pendingApproval = ref<PendingApproval | null>(null);
const authorizedTools = ref<AuthorizedTool[]>([]);
const recentTraces = ref<RunTrace[]>([]);
const loadingSide = ref(false);

const sessionStorageKey = 'consul_java_agent_session_id';
const currentUser = computed(() => userStore.getUserInfo());
const sessionId = ref(localStorage.getItem(sessionStorageKey) || `admin-${Date.now()}`);

const quickPrompts = [
  '查下 A8001 的实时库存和最近 7 天出入库流水',
  '把 A8001 入库 50 箱，备注佛山新到货',
  '查下商城热销榜前五，并看下 B6002 库存',
  '把 B6002 出库 10 箱，备注门店自提',
];

const generateId = () => `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`;

const authHeaders = (): Record<string, string> => ({
  'Content-Type': 'application/json',
  Authorization: `Bearer ${userStore.getToken()}`,
});

async function* parseSse(response: Response): AsyncGenerator<{ type: string; data: Record<string, any> }> {
  if (!response.body) return;
  const reader = response.body.getReader();
  const decoder = new TextDecoder('utf-8');
  let buffer = '';
  while (true) {
    const { value, done } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true });
    let idx: number;
    while ((idx = buffer.indexOf('\n\n')) >= 0) {
      const frame = buffer.slice(0, idx);
      buffer = buffer.slice(idx + 2);
      let dataLine = '';
      for (const line of frame.split('\n')) {
        if (line.startsWith('data:')) {
          dataLine += line.slice(5).trim();
        }
      }
      if (!dataLine) continue;
      try {
        const parsed = JSON.parse(dataLine);
        yield { type: parsed.type, data: parsed.data || {} };
      } catch {
        // ignore malformed frame
      }
    }
  }
}

const consumeAgentStream = async (response: Response, assistantId: string) => {
  const updateAssistant = (patch: Partial<ChatMessage>) => {
    const target = messages.value.find((m) => m.id === assistantId);
    if (target) Object.assign(target, patch);
  };
  const getTarget = () => messages.value.find((m) => m.id === assistantId);

  let streamed = '';
  for await (const ev of parseSse(response)) {
    if (ev.type === 'session') {
      if (ev.data.session_id) {
        sessionId.value = ev.data.session_id;
        localStorage.setItem(sessionStorageKey, ev.data.session_id);
      }
    } else if (ev.type === 'tool_start') {
      const target = getTarget();
      const steps = [...(target?.steps || [])];
      steps.push({
        tool: ev.data.tool,
        mode: ev.data.mode,
        parallel: Boolean(ev.data.parallel),
        status: 'running',
      });
      updateAssistant({ steps });
    } else if (ev.type === 'tool_result') {
      const target = getTarget();
      const steps = [...(target?.steps || [])];
      const idx = [...steps].reverse().findIndex((s) => s.tool === ev.data.tool && s.status === 'running');
      if (idx >= 0) {
        const realIdx = steps.length - 1 - idx;
        steps[realIdx] = {
          ...steps[realIdx],
          ok: Boolean(ev.data.ok),
          durationMs: ev.data.duration_ms,
          status: ev.data.ok ? 'done' : 'error',
        };
      }
      updateAssistant({ steps });
    } else if (ev.type === 'token') {
      streamed += ev.data.content || '';
      updateAssistant({ content: streamed });
    } else if (ev.type === 'approval_required') {
      pendingApproval.value = ev.data as PendingApproval;
      updateAssistant({
        content: streamed || `已生成「${ev.data.title}」确认单，请核对右侧审批卡片后点击确认执行。`,
        status: 'waiting_approval',
      });
    } else if (ev.type === 'error') {
      throw new Error(ev.data.message || 'Agent 执行失败');
    } else if (ev.type === 'done') {
      if (!ev.data.waiting_approval) {
        updateAssistant({
          content: streamed || getTarget()?.content || '已完成处理。',
          status: 'done',
        });
      }
    }
  }
};

const sendMessage = async (preset?: string) => {
  const text = (preset ?? inputValue.value).trim();
  if (!text || isSending.value) return;

  messages.value.push({
    id: generateId(),
    role: 'user',
    content: text,
    createdAt: new Date().toLocaleTimeString(),
  });
  if (!preset) inputValue.value = '';
  isSending.value = true;

  const assistantId = generateId();
  messages.value.push({
    id: assistantId,
    role: 'assistant',
    content: '',
    createdAt: new Date().toLocaleTimeString(),
    status: 'streaming',
    steps: [],
  });

  try {
    const response = await fetch('/api/agent/chat/stream', {
      method: 'POST',
      headers: { ...authHeaders(), Accept: 'text/event-stream' },
      body: JSON.stringify({
        session_id: sessionId.value,
        message: text,
      }),
    });
    if (!response.ok) {
      throw new Error(`请求失败（HTTP ${response.status}）`);
    }
    await consumeAgentStream(response, assistantId);
  } catch (error) {
    const msg = (error as Error).message || 'AI 对话失败';
    ElMessage.error(msg);
    const target = messages.value.find((m) => m.id === assistantId);
    if (target) {
      target.content = `执行失败：${msg}`;
      target.status = 'error';
    }
  } finally {
    isSending.value = false;
    void loadObservability();
  }
};

const submitDecision = async (approved: boolean) => {
  if (!pendingApproval.value || isSending.value) return;
  const approval = pendingApproval.value;
  isSending.value = true;

  const assistantId = generateId();
  messages.value.push({
    id: assistantId,
    role: 'assistant',
    content: '',
    createdAt: new Date().toLocaleTimeString(),
    status: 'streaming',
    steps: [],
  });

  try {
    const response = await fetch(`/api/agent/approvals/${approval.approval_id}/decision`, {
      method: 'POST',
      headers: { ...authHeaders(), Accept: 'text/event-stream' },
      body: JSON.stringify({
        session_id: sessionId.value,
        approved,
        comment: decisionComment.value || undefined,
      }),
    });
    if (!response.ok) {
      throw new Error(`审批提交失败（HTTP ${response.status}）`);
    }
    pendingApproval.value = null;
    decisionComment.value = '';
    await consumeAgentStream(response, assistantId);
    ElMessage.success(approved ? '已确认并执行写操作' : '已拒绝该操作');
  } catch (error) {
    const msg = (error as Error).message || '审批提交失败';
    ElMessage.error(msg);
    const target = messages.value.find((m) => m.id === assistantId);
    if (target) {
      target.content = `审批恢复失败：${msg}`;
      target.status = 'error';
    }
  } finally {
    isSending.value = false;
    void loadObservability();
  }
};

const resetConversation = () => {
  sessionId.value = `admin-${Date.now()}`;
  localStorage.setItem(sessionStorageKey, sessionId.value);
  messages.value = [];
  pendingApproval.value = null;
  decisionComment.value = '';
};

const loadObservability = async () => {
  loadingSide.value = true;
  try {
    const [toolsRes, tracesRes] = await Promise.all([
      fetch('/api/agent/tools', { headers: authHeaders() }),
      fetch('/api/agent/traces?limit=12', { headers: authHeaders() }),
    ]);
    if (toolsRes.ok) {
      const json = await toolsRes.json();
      authorizedTools.value = json?.data || [];
    }
    if (tracesRes.ok) {
      const json = await tracesRes.json();
      recentTraces.value = json?.data || [];
    }
  } catch (err) {
    console.warn('拉取 Agent 观测数据失败:', err);
  } finally {
    loadingSide.value = false;
  }
};

const agentDisabled = ref(false);

onMounted(async () => {
  localStorage.setItem(sessionStorageKey, sessionId.value);
  try {
    const r = await fetch('/api/agent/status');
    const json = r.ok ? await r.json() : null;
    if (json?.data?.enabled === false) {
      agentDisabled.value = true;
      return;
    }
  } catch {
    // ignore
  }
  void loadObservability();
});
</script>

<template>
  <div class="ai-workbench">
    <el-card v-if="agentDisabled" shadow="never">
      <el-empty description="当前线上环境已关闭 AI Agent（如需开启可在部署环境变量设置 LQZC_AGENT_ENABLED=true）" />
    </el-card>
    <el-row v-else :gutter="14" class="workbench-row">
      <el-col :xs="24" :lg="16">
        <el-card shadow="never" class="chat-card">
          <template #header>
            <div class="card-header">
              <div>
                <div class="title">陶选 ERP 超级 Agent 工作台</div>
                <div class="subtitle">
                  Java 21 原生内核 · FlexPool 并行查库 · 自然语言入库 / 出库 / 冲正（高危写操作强制审批）
                </div>
              </div>
              <div class="header-actions">
                <el-tag type="success" effect="plain" size="small">
                  {{ currentUser?.username || 'ADMIN' }}
                </el-tag>
                <el-button size="small" @click="resetConversation">新建会话</el-button>
              </div>
            </div>
          </template>

          <div class="quick-bar">
            <span class="quick-label">快捷指令：</span>
            <el-tag
              v-for="q in quickPrompts"
              :key="q"
              size="small"
              effect="plain"
              class="quick-chip"
              @click="sendMessage(q)"
            >
              {{ q }}
            </el-tag>
          </div>

          <div class="message-list">
            <div v-if="messages.length === 0" class="empty-state">
              试试直接说：“把 A8001 入库 50 箱，备注佛山新到货”，或“查下 A8001 库存和商城热销榜”
            </div>
            <div v-for="item in messages" :key="item.id" :class="['message-item', item.role]">
              <div class="message-meta">
                <span>{{ item.role === 'user' ? '店员 / 管理员' : 'TaoXuan Agent' }}</span>
                <span>{{ item.createdAt }}</span>
              </div>

              <div v-if="item.steps && item.steps.length" class="steps-bar">
                <el-tag
                  v-for="(s, idx) in item.steps"
                  :key="`${s.tool}-${idx}`"
                  size="small"
                  :type="s.status === 'error' ? 'danger' : s.status === 'done' ? 'success' : 'info'"
                  effect="light"
                >
                  {{ s.tool }}
                  <span v-if="s.parallel"> · 并行</span>
                  <span v-if="s.durationMs != null"> · {{ s.durationMs }}ms</span>
                </el-tag>
              </div>

              <div class="message-content">{{ item.content || (item.status === 'streaming' ? '思考中...' : '') }}</div>
            </div>
          </div>

          <div class="composer">
            <el-input
              v-model="inputValue"
              type="textarea"
              :rows="2"
              resize="none"
              placeholder="输入自然语言指令（如：把 A8001 入库 50 箱 / 查 B6002 近 7 天流水 / 冲正流水 #12）"
              @keydown.enter.exact.prevent="sendMessage()"
            />
            <div class="composer-footer">
              <span class="session-hint">Session: {{ sessionId }}</span>
              <el-button type="primary" :loading="isSending" @click="sendMessage()">发送</el-button>
            </div>
          </div>
        </el-card>
      </el-col>

      <el-col :xs="24" :lg="8">
        <div class="side-stack">
          <!-- 人机协同审批卡片 -->
          <el-card shadow="never" :class="['side-card', pendingApproval ? 'approval-active' : '']">
            <template #header>
              <div class="card-header">
                <span class="side-title">写操作审批确认</span>
                <el-tag v-if="pendingApproval" type="warning" size="small">待确认</el-tag>
                <el-tag v-else type="info" effect="plain" size="small">空闲</el-tag>
              </div>
            </template>

            <div v-if="pendingApproval" class="approval-box">
              <div class="approval-title">{{ pendingApproval.title }}</div>
              <div class="approval-summary">{{ pendingApproval.summary }}</div>
              <div class="approval-kv">
                <div v-for="(val, key) in pendingApproval.details" :key="String(key)" class="kv-row">
                  <span class="kv-k">{{ key }}</span>
                  <span class="kv-v">{{ val }}</span>
                </div>
              </div>
              <el-input
                v-model="decisionComment"
                size="small"
                placeholder="审批备注（可选）"
                style="margin-top: 8px"
              />
              <div class="approval-actions">
                <el-button type="primary" size="small" :loading="isSending" @click="submitDecision(true)">
                  确认执行
                </el-button>
                <el-button size="small" :disabled="isSending" @click="submitDecision(false)">
                  取消操作
                </el-button>
              </div>
            </div>
            <div v-else class="muted-empty">
              入库、出库、冲正等高危写操作会自动在此生成变更预览卡片，确认后才会落库。
            </div>
          </el-card>

          <!-- 实时执行 Trace -->
          <el-card shadow="never" class="side-card">
            <template #header>
              <div class="card-header">
                <span class="side-title">执行 Trace 观测 ({{ recentTraces.length }})</span>
                <el-button link size="small" :loading="loadingSide" @click="loadObservability">刷新</el-button>
              </div>
            </template>

            <div v-if="recentTraces.length === 0" class="muted-empty">暂无运行轨迹</div>
            <div v-else class="trace-list">
              <div v-for="t in recentTraces.slice(0, 6)" :key="t.run_id" class="trace-item">
                <div class="trace-top">
                  <span class="trace-query">{{ t.user_query }}</span>
                  <el-tag
                    size="small"
                    :type="t.status === 'COMPLETED' ? 'success' : t.status === 'WAITING_APPROVAL' ? 'warning' : 'danger'"
                  >
                    {{ t.status }}
                  </el-tag>
                </div>
                <div class="trace-meta">
                  {{ t.steps }} 步 · 总计 {{ t.total_duration_ms }}ms · LLM {{ t.llm_duration_ms }}ms
                  <span v-if="t.tool_traces && t.tool_traces.length">
                    · 工具 {{ t.tool_traces.length }} 次
                  </span>
                </div>
              </div>
            </div>
          </el-card>

          <!-- 已授权工具清单 -->
          <el-card shadow="never" class="side-card">
            <template #header>
              <div class="card-header">
                <span class="side-title">当前角色已授权工具 ({{ authorizedTools.length }})</span>
              </div>
            </template>
            <div class="tool-chips">
              <el-tag
                v-for="tool in authorizedTools"
                :key="tool.name"
                size="small"
                :type="tool.access_mode === 'WRITE_APPROVAL' ? 'warning' : 'info'"
                effect="plain"
                :title="tool.description"
              >
                {{ tool.name }}
              </el-tag>
            </div>
          </el-card>
        </div>
      </el-col>
    </el-row>
  </div>
</template>

<style scoped>
.ai-workbench {
  height: 100%;
  display: flex;
  flex-direction: column;
}
.workbench-row {
  flex: 1;
  min-height: 0;
}
.chat-card {
  height: calc(100vh - 108px);
  display: flex;
  flex-direction: column;
}
.chat-card :deep(.el-card__body) {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
  padding: 12px 16px;
}
.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.title {
  font-size: 15px;
  font-weight: 600;
  color: #0f172a;
}
.subtitle {
  font-size: 12px;
  color: #64748b;
  margin-top: 2px;
}
.header-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.quick-bar {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.quick-label {
  font-size: 12px;
  color: #64748b;
}
.quick-chip {
  cursor: pointer;
}
.message-list {
  flex: 1;
  overflow-y: auto;
  padding: 8px 4px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.empty-state {
  margin: auto;
  color: #94a3b8;
  font-size: 13px;
  text-align: center;
}
.message-item {
  max-width: 88%;
  border-radius: 12px;
  padding: 10px 12px;
  font-size: 13px;
  line-height: 1.6;
}
.message-item.user {
  align-self: flex-end;
  background: #0f172a;
  color: #fff;
}
.message-item.assistant {
  align-self: flex-start;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  color: #0f172a;
}
.message-meta {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  font-size: 11px;
  opacity: 0.7;
  margin-bottom: 4px;
}
.steps-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin-bottom: 6px;
}
.message-content {
  white-space: pre-wrap;
  word-break: break-word;
}
.composer {
  margin-top: 10px;
  border-top: 1px solid #e2e8f0;
  padding-top: 10px;
}
.composer-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 8px;
}
.session-hint {
  font-size: 11px;
  color: #94a3b8;
  font-family: monospace;
}
.side-stack {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.side-card :deep(.el-card__body) {
  padding: 12px 14px;
}
.approval-active {
  border-color: #f59e0b;
  background: #fffbeb;
}
.side-title {
  font-size: 13.5px;
  font-weight: 600;
  color: #0f172a;
}
.approval-title {
  font-weight: 600;
  font-size: 14px;
  color: #92400e;
}
.approval-summary {
  font-size: 12px;
  color: #78350f;
  margin-top: 4px;
}
.approval-kv {
  margin-top: 8px;
  background: #fff;
  border: 1px solid #fde68a;
  border-radius: 8px;
  padding: 8px 10px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.kv-row {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  gap: 8px;
}
.kv-k {
  color: #64748b;
}
.kv-v {
  color: #0f172a;
  font-weight: 500;
  text-align: right;
}
.approval-actions {
  display: flex;
  gap: 8px;
  margin-top: 10px;
}
.muted-empty {
  font-size: 12px;
  color: #94a3b8;
  line-height: 1.6;
}
.trace-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.trace-item {
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  padding: 8px 10px;
  background: #f8fafc;
}
.trace-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}
.trace-query {
  font-size: 12px;
  font-weight: 500;
  color: #0f172a;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.trace-meta {
  font-size: 11px;
  color: #64748b;
  margin-top: 4px;
}
.tool-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
</style>
