import { useState, useEffect, useRef } from "react";
import { MessageCircle, X, Send, Bot, Plus, ShieldAlert, Check, Ban } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { ScrollArea } from "@/components/ui/scroll-area";
import ReactMarkdown from "react-markdown";
import { getCustomerToken } from "@/lib/api";

interface ToolStep {
  tool: string;
  parallel?: boolean;
  durationMs?: number;
  status: "running" | "done" | "error";
}

interface PendingApproval {
  approval_id: string;
  tool: string;
  title: string;
  summary: string;
  risk_level: string;
  details: Record<string, unknown>;
}

interface Message {
  id: string;
  content: string;
  isUser: boolean;
  timestamp: Date;
  status?: string;
  steps?: ToolStep[];
  approval?: PendingApproval | null;
}

async function* parseSseStream(
  response: Response,
): AsyncGenerator<{ type: string; data: Record<string, any> }, void, unknown> {
  if (!response.body) return;
  const reader = response.body.getReader();
  const decoder = new TextDecoder("utf-8");
  let buffer = "";

  while (true) {
    const { value, done } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true });
    let idx: number;
    while ((idx = buffer.indexOf("\n\n")) >= 0) {
      const frame = buffer.slice(0, idx);
      buffer = buffer.slice(idx + 2);
      let dataLine = "";
      for (const line of frame.split("\n")) {
        if (line.startsWith("data:")) {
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

const AIAssistant = () => {
  const [agentEnabled, setAgentEnabled] = useState(false);
  const [isOpen, setIsOpen] = useState(false);
  const [messages, setMessages] = useState<Message[]>([]);
  const [inputValue, setInputValue] = useState("");
  const [isLoading, setIsLoading] = useState(false);
  const [tipIndex, setTipIndex] = useState(0);
  const scrollAreaRef = useRef<HTMLDivElement>(null);
  const abortControllerRef = useRef<AbortController | null>(null);

  const tips = ["有什么问题可以问我哦～", "我是您的专属瓷砖顾问！"];

  useEffect(() => {
    fetch("/api/mall/agent/status")
      .then((r) => (r.ok ? r.json() : null))
      .then((json) => {
        if (json?.data?.enabled === true) {
          setAgentEnabled(true);
        }
      })
      .catch(() => {});
  }, []);

  useEffect(() => {
    if (!isOpen) {
      const interval = setInterval(() => {
        setTipIndex((prev) => (prev + 1) % tips.length);
      }, 3000);
      return () => clearInterval(interval);
    }
  }, [isOpen, tips.length]);

  useEffect(() => {
    if (scrollAreaRef.current) {
      const scrollElement = scrollAreaRef.current.querySelector("[data-radix-scroll-area-viewport]");
      if (scrollElement) {
        scrollElement.scrollTop = scrollElement.scrollHeight;
      }
    }
  }, [messages]);

  const generateId = () => Date.now().toString() + Math.random().toString(36).slice(2, 9);

  const getSessionId = () => {
    let sessionId = localStorage.getItem("mall_java_agent_session_id");
    if (!sessionId) {
      sessionId = "mall-" + generateId();
      localStorage.setItem("mall_java_agent_session_id", sessionId);
    }
    return sessionId;
  };

  const resetSession = () => {
    const next = "mall-" + generateId();
    localStorage.setItem("mall_java_agent_session_id", next);
    setMessages([]);
  };

  const consumeStream = async (response: Response, aiMessageId: string) => {
    let streamed = "";
    for await (const ev of parseSseStream(response)) {
      if (ev.type === "session" && ev.data.session_id) {
        localStorage.setItem("mall_java_agent_session_id", ev.data.session_id);
      } else if (ev.type === "tool_start") {
        setMessages((prev) =>
          prev.map((m) =>
            m.id === aiMessageId
              ? {
                  ...m,
                  steps: [
                    ...(m.steps || []),
                    { tool: ev.data.tool, parallel: Boolean(ev.data.parallel), status: "running" },
                  ],
                }
              : m,
          ),
        );
      } else if (ev.type === "tool_result") {
        setMessages((prev) =>
          prev.map((m) => {
            if (m.id !== aiMessageId) return m;
            const steps = [...(m.steps || [])];
            const revIdx = [...steps].reverse().findIndex((s) => s.tool === ev.data.tool && s.status === "running");
            if (revIdx >= 0) {
              const realIdx = steps.length - 1 - revIdx;
              steps[realIdx] = {
                ...steps[realIdx],
                durationMs: ev.data.duration_ms,
                status: ev.data.ok ? "done" : "error",
              };
            }
            return { ...m, steps };
          }),
        );
      } else if (ev.type === "token") {
        streamed += ev.data.content || "";
        setMessages((prev) =>
          prev.map((m) => (m.id === aiMessageId ? { ...m, content: streamed } : m)),
        );
      } else if (ev.type === "approval_required") {
        setMessages((prev) =>
          prev.map((m) =>
            m.id === aiMessageId
              ? {
                  ...m,
                  content: streamed || "该操作涉及订单资金变更，请核对下方信息后确认：",
                  approval: ev.data as PendingApproval,
                  status: "waiting_approval",
                }
              : m,
          ),
        );
      } else if (ev.type === "error") {
        throw new Error(ev.data.message || "流式会话异常");
      } else if (ev.type === "done") {
        if (!ev.data.waiting_approval) {
          setMessages((prev) =>
            prev.map((m) =>
              m.id === aiMessageId
                ? { ...m, content: streamed || m.content || "已为您处理完成。", status: "done" }
                : m,
            ),
          );
        }
      }
    }
  };

  const sendMessage = async () => {
    if (!inputValue.trim() || isLoading) return;
    const token = getCustomerToken();
    if (!token) {
      setMessages((prev) => [
        ...prev,
        {
          id: generateId(),
          content: "请先登录商城账号，再使用智能客服为您查询订单、同步支付状态或申请退款。",
          isUser: false,
          timestamp: new Date(),
          status: "forbidden",
        },
      ]);
      return;
    }

    const userText = inputValue.trim();
    setMessages((prev) => [
      ...prev,
      { id: generateId(), content: userText, isUser: true, timestamp: new Date() },
    ]);
    setInputValue("");
    setIsLoading(true);

    const aiMessageId = generateId();
    setMessages((prev) => [
      ...prev,
      { id: aiMessageId, content: "", isUser: false, timestamp: new Date(), steps: [] },
    ]);

    try {
      if (abortControllerRef.current) abortControllerRef.current.abort();
      abortControllerRef.current = new AbortController();

      const response = await fetch("/api/mall/agent/chat/stream", {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Accept: "text/event-stream",
          Authorization: `Bearer ${token}`,
        },
        body: JSON.stringify({
          session_id: getSessionId(),
          message: userText,
        }),
        signal: abortControllerRef.current.signal,
      });

      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      await consumeStream(response, aiMessageId);
    } catch (error) {
      if ((error as Error)?.name === "AbortError") return;
      const msg = error instanceof Error ? error.message : "请稍后再试";
      setMessages((prev) =>
        prev.map((m) =>
          m.id === aiMessageId ? { ...m, content: `请求失败：${msg}`, status: "error" } : m,
        ),
      );
    } finally {
      setIsLoading(false);
    }
  };

  const handleApprovalDecision = async (messageId: string, approval: PendingApproval, approved: boolean) => {
    const token = getCustomerToken();
    if (!token || isLoading) return;

    setIsLoading(true);
    setMessages((prev) =>
      prev.map((m) => (m.id === messageId ? { ...m, approval: null } : m)),
    );

    const aiMessageId = generateId();
    setMessages((prev) => [
      ...prev,
      { id: aiMessageId, content: "", isUser: false, timestamp: new Date(), steps: [] },
    ]);

    try {
      const response = await fetch(`/api/mall/agent/approvals/${approval.approval_id}/decision`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Accept: "text/event-stream",
          Authorization: `Bearer ${token}`,
        },
        body: JSON.stringify({
          session_id: getSessionId(),
          approved,
          comment: approved ? "客户确认执行" : "客户取消操作",
        }),
      });
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      await consumeStream(response, aiMessageId);
    } catch (error) {
      const msg = error instanceof Error ? error.message : "操作失败";
      setMessages((prev) =>
        prev.map((m) =>
          m.id === aiMessageId ? { ...m, content: `审批处理失败：${msg}`, status: "error" } : m,
        ),
      );
    } finally {
      setIsLoading(false);
    }
  };

  if (!agentEnabled) {
    return null;
  }

  return (
    <div className="fixed bottom-5 right-5 z-50">
      {!isOpen && (
        <div className="flex items-center gap-2.5">
          <div className="hidden sm:block rounded-full bg-white border border-stone-200 shadow-md px-3.5 py-2 text-xs font-medium text-slate-700">
            {tips[tipIndex]}
          </div>
          <Button
            onClick={() => setIsOpen(true)}
            className="h-12 w-12 rounded-full bg-slate-900 hover:bg-slate-800 text-white shadow-lg"
            size="icon"
          >
            <MessageCircle className="h-5 w-5" />
          </Button>
        </div>
      )}

      {isOpen && (
        <div className="w-[370px] sm:w-[400px] h-[540px] rounded-2xl border border-stone-200 bg-white shadow-2xl flex flex-col overflow-hidden">
          <div className="px-4 py-3 bg-slate-900 text-white flex items-center justify-between">
            <div className="flex items-center gap-2">
              <Bot className="h-4 w-4 text-amber-400" />
              <div>
                <div className="text-sm font-semibold">陶选智能顾问</div>
                <div className="text-[11px] text-slate-300">选砖查库存 · 查订单同步支付 · 一键退款</div>
              </div>
            </div>
            <div className="flex items-center gap-1">
              <Button
                variant="ghost"
                size="icon"
                className="h-7 w-7 text-slate-300 hover:text-white hover:bg-white/10"
                onClick={resetSession}
                title="新对话"
              >
                <Plus className="h-4 w-4" />
              </Button>
              <Button
                variant="ghost"
                size="icon"
                className="h-7 w-7 text-slate-300 hover:text-white hover:bg-white/10"
                onClick={() => setIsOpen(false)}
              >
                <X className="h-4 w-4" />
              </Button>
            </div>
          </div>

          <ScrollArea ref={scrollAreaRef} className="flex-1 p-3.5 bg-[#FAF9F7]">
            {messages.length === 0 ? (
              <div className="text-center py-8 space-y-3">
                <p className="text-xs text-slate-500">您好！可以直接问我：</p>
                <div className="flex flex-col gap-1.5">
                  {[
                    "查下 A8001 有多少库存？热销榜前五是什么？",
                    "查下我最近的订单状态",
                    "我刚付款了但还显示待支付，帮我同步一下",
                  ].map((q) => (
                    <button
                      key={q}
                      type="button"
                      onClick={() => setInputValue(q)}
                      className="text-left text-xs px-3 py-2 rounded-xl bg-white border border-stone-200 hover:border-slate-400 text-slate-700 transition-colors"
                    >
                      {q}
                    </button>
                  ))}
                </div>
              </div>
            ) : (
              <div className="space-y-3">
                {messages.map((msg) => (
                  <div key={msg.id} className={`flex flex-col ${msg.isUser ? "items-end" : "items-start"}`}>
                    <div
                      className={`max-w-[88%] rounded-2xl px-3.5 py-2.5 text-xs leading-relaxed ${
                        msg.isUser
                          ? "bg-slate-900 text-white"
                          : "bg-white border border-stone-200 text-slate-800 shadow-sm"
                      }`}
                    >
                      {!msg.isUser && msg.steps && msg.steps.length > 0 && (
                        <div className="flex flex-wrap gap-1 mb-2">
                          {msg.steps.map((s, i) => (
                            <span
                              key={`${s.tool}-${i}`}
                              className={`inline-flex items-center px-1.5 py-0.5 rounded text-[10px] font-medium ${
                                s.status === "error"
                                  ? "bg-rose-50 text-rose-600"
                                  : s.status === "done"
                                    ? "bg-emerald-50 text-emerald-700"
                                    : "bg-stone-100 text-slate-500"
                              }`}
                            >
                              {s.tool}
                              {s.parallel ? " · 并行" : ""}
                              {s.durationMs != null ? ` ${s.durationMs}ms` : ""}
                            </span>
                          ))}
                        </div>
                      )}

                      <div className="prose prose-xs max-w-none break-words">
                        <ReactMarkdown>{msg.content || (isLoading && !msg.isUser ? "思考中..." : "")}</ReactMarkdown>
                      </div>

                      {msg.approval && (
                        <div className="mt-2.5 rounded-xl border border-amber-200 bg-amber-50/80 p-2.5 space-y-2">
                          <div className="flex items-center gap-1.5 text-amber-900 font-semibold text-xs">
                            <ShieldAlert className="h-3.5 w-3.5 text-amber-600" />
                            {msg.approval.title}
                          </div>
                          <p className="text-[11px] text-amber-800">{msg.approval.summary}</p>
                          <div className="bg-white/90 rounded-lg p-2 space-y-1 border border-amber-100">
                            {Object.entries(msg.approval.details || {}).map(([k, v]) => (
                              <div key={k} className="flex justify-between text-[11px] gap-2">
                                <span className="text-slate-500">{k}</span>
                                <span className="text-slate-900 font-medium text-right">{String(v)}</span>
                              </div>
                            ))}
                          </div>
                          <div className="flex gap-2 pt-1">
                            <Button
                              size="sm"
                              className="h-7 text-xs flex-1 bg-slate-900 hover:bg-slate-800 text-white"
                              disabled={isLoading}
                              onClick={() => handleApprovalDecision(msg.id, msg.approval!, true)}
                            >
                              <Check className="h-3 w-3 mr-1" />
                              确认执行
                            </Button>
                            <Button
                              size="sm"
                              variant="outline"
                              className="h-7 text-xs flex-1 border-stone-300"
                              disabled={isLoading}
                              onClick={() => handleApprovalDecision(msg.id, msg.approval!, false)}
                            >
                              <Ban className="h-3 w-3 mr-1" />
                              取消
                            </Button>
                          </div>
                        </div>
                      )}
                    </div>
                  </div>
                ))}
              </div>
            )}
          </ScrollArea>

          <form
            className="p-2.5 border-t border-stone-200 bg-white flex gap-2"
            onSubmit={(e) => {
              e.preventDefault();
              void sendMessage();
            }}
          >
            <Input
              value={inputValue}
              onChange={(e) => setInputValue(e.target.value)}
              placeholder="输入问题，例如：查下我的订单..."
              className="h-9 text-xs rounded-full bg-stone-50 border-stone-200"
              disabled={isLoading}
            />
            <Button
              type="submit"
              size="icon"
              disabled={isLoading || !inputValue.trim()}
              className="h-9 w-9 rounded-full bg-slate-900 hover:bg-slate-800 text-white shrink-0"
            >
              <Send className="h-4 w-4" />
            </Button>
          </form>
        </div>
      )}
    </div>
  );
};

export default AIAssistant;
