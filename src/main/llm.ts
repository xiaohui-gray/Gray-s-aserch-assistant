import { net } from 'electron'
import type { ChatMessage, IntentCard, LLMSettings, PlayerMeta, PlayerState } from '../shared/types'

export type Part =
  | { type: 'text'; text: string }
  | { type: 'image_url'; image_url: { url: string; detail?: string } }

export interface Msg {
  role: 'system' | 'user' | 'assistant'
  content: string | Part[]
}

export class LLMError extends Error {
  constructor(message: string, readonly status?: number) {
    super(message)
  }
}

/**
 * OpenAI 兼容网关：一个 base_url + key，三个模型槽（问答 / 视觉 / 打分）可分别覆盖。
 * 图片以 base64 data URL 内联（DeepSeek 官方支持），走 net.fetch 以沿用系统代理。
 */
export class LLMProvider {
  constructor(
    readonly cfg: LLMSettings,
    private readonly apiKey: string
  ) {}

  get available(): boolean {
    return !!this.apiKey && !!this.cfg.model
  }

  modelFor(kind: 'chat' | 'vision' | 'filter'): string {
    if (kind === 'vision') return this.cfg.modelVision || this.cfg.model
    if (kind === 'filter') return this.cfg.modelFilter || this.cfg.model
    return this.cfg.model
  }

  private endpoint(): string {
    const b = this.cfg.baseUrl.trim().replace(/\/+$/, '')
    return /\/v\d+$/.test(b) ? `${b}/chat/completions` : `${b}/v1/chat/completions`
  }

  async run(
    messages: Msg[],
    opts: { model?: string; temperature?: number; timeoutMs?: number; onDelta?: (d: string) => void } = {}
  ): Promise<string> {
    const model = opts.model || this.cfg.model
    const stream = !!opts.onDelta
    const ctrl = new AbortController()
    const timer = opts.timeoutMs ? setTimeout(() => ctrl.abort(), opts.timeoutMs) : undefined
    try {
      const res = await net.fetch(this.endpoint(), {
        method: 'POST',
        signal: ctrl.signal,
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${this.apiKey}`
        },
        body: JSON.stringify({
          model,
          messages,
          stream,
          temperature: opts.temperature ?? 0.3
        })
      })
      if (!res.ok) {
        const t = await res.text()
        throw new LLMError(`API ${res.status}：${t.slice(0, 300)}`, res.status)
      }
      if (!stream) {
        const j = (await res.json()) as {
          choices?: { message?: { content?: string } }[]
        }
        return j.choices?.[0]?.message?.content ?? ''
      }
      if (!res.body) throw new LLMError('响应没有 body')
      const reader = res.body.getReader()
      const dec = new TextDecoder()
      let buf = ''
      let full = ''
      while (true) {
        const { done, value } = await reader.read()
        if (done) break
        buf += dec.decode(value, { stream: true })
        let idx: number
        while ((idx = buf.indexOf('\n')) >= 0) {
          const line = buf.slice(0, idx).trim()
          buf = buf.slice(idx + 1)
          if (!line.startsWith('data:')) continue
          const data = line.slice(5).trim()
          if (data === '[DONE]') return full
          try {
            const j = JSON.parse(data) as { choices?: { delta?: { content?: string } }[] }
            const d = j.choices?.[0]?.delta?.content
            if (typeof d === 'string' && d) {
              full += d
              opts.onDelta?.(d)
            }
          } catch {
            /* 非 JSON 行忽略 */
          }
        }
      }
      return full
    } finally {
      if (timer) clearTimeout(timer)
    }
  }
}

export function formatSec(s: number | undefined | null): string {
  if (!s || !isFinite(s) || s <= 0) return '--:--'
  const m = Math.floor(s / 60)
  const r = Math.floor(s % 60)
  return `${m}:${String(r).padStart(2, '0')}`
}

export interface QnAContext {
  key: string
  question: string
  image?: string
  intent?: IntentCard | null
  meta?: PlayerMeta | null
  state?: PlayerState | null
}

function systemPrompt(ctx: QnAContext): string {
  const lines: string[] = ['你是「灰の搜索助手」里的学习助手，用户正在通过视频学习。以下是背景信息：']
  if (ctx.intent) lines.push(`[本次学习意图] ${ctx.intent.query}${ctx.intent.goal ? ` —— ${ctx.intent.goal}` : ''}`)
  if (ctx.meta) {
    lines.push(`[正在观看] 《${ctx.meta.title}》${ctx.meta.author ? ` / ${ctx.meta.author}` : ''}`)
    if (ctx.meta.desc) lines.push(`[视频简介] ${ctx.meta.desc}`)
  }
  if (ctx.state && ctx.state.currentTime > 0)
    lines.push(`[播放进度] ${formatSec(ctx.state.currentTime)} / ${formatSec(ctx.state.duration)}`)
  lines.push(
    ctx.image
      ? '[附加内容] 本条消息附有一张当前画面截图。先读出画面中的文字（板书、PPT、硬字幕），再据此回答。'
      : '注意：你看不到视频画面，除非用户附上截图。'
  )
  lines.push(
    '原则：',
    '1. 优先依据用户提供的截图和文字；没有依据时按通用知识回答，并明确说明"视频里没讲，以下是一般解释"。',
    '2. 先给直觉解释，再给精确定义；需要时给一个具体例子。',
    '3. 中文、简洁、不堆砌；用户追问时再逐步深入。',
    '4. 不编造视频内容。'
  )
  return lines.join('\n')
}

/** 问答服务：按视频保存对话；历史轮次只保留文本（图片只在最新一轮，避免重复计费） */
export class QnAService {
  private convs = new Map<string, ChatMessage[]>()

  history(key: string): ChatMessage[] {
    return this.convs.get(key) ?? []
  }

  push(key: string, ...msgs: Omit<ChatMessage, 'id' | 'createdAt'>[]): void {
    const list = this.convs.get(key) ?? []
    for (const m of msgs) list.push({ ...m, id: Math.random().toString(36).slice(2), createdAt: Date.now() })
    this.convs.set(key, list.slice(-40))
  }

  build(ctx: QnAContext): Msg[] {
    const hist = this.history(ctx.key)
      .slice(-12)
      .map((m) => ({ role: m.role, content: m.content }) as Msg)
    const user: Msg = ctx.image
      ? {
          role: 'user',
          content: [
            { type: 'text', text: ctx.question },
            { type: 'image_url', image_url: { url: ctx.image, detail: 'original' } }
          ]
        }
      : { role: 'user', content: ctx.question }
    return [{ role: 'system', content: systemPrompt(ctx) }, ...hist, user]
  }
}

/** L3：整页结果一次调用打分。只输出 JSON；解析失败时抛错，调用方降级为不打分。 */
export async function scoreItems(
  provider: LLMProvider,
  query: string,
  goal: string | undefined,
  items: { url: string; title: string; author: string; desc?: string }[]
): Promise<Map<string, { score: number; reason: string }>> {
  const list = items.map((it, i) => ({
    i,
    t: it.title.slice(0, 80),
    a: it.author.slice(0, 30),
    d: (it.desc ?? '').slice(0, 60)
  }))
  const prompt = [
    `用户正在学习：「${query}」${goal ? `，目标：${goal}` : ''}。`,
    '下面是视频搜索结果。请为每条打相关性分：0-100；≥60 表示与学习意图相关，<40 表示无关或纯娱乐。',
    '并用不超过 15 个字给出理由。',
    '只输出 JSON，格式：{"items":[{"i":0,"score":85,"reason":"..."}]}',
    JSON.stringify(list)
  ].join('\n')
  const out = await provider.run([{ role: 'user', content: prompt }], {
    model: provider.modelFor('filter'),
    temperature: 0,
    timeoutMs: 45_000
  })
  const a = out.indexOf('{')
  const b = out.lastIndexOf('}')
  if (a < 0 || b <= a) throw new LLMError('打分结果不是 JSON')
  const j = JSON.parse(out.slice(a, b + 1)) as { items?: { i: number; score: number; reason?: string }[] }
  const map = new Map<string, { score: number; reason: string }>()
  for (const it of j.items ?? []) {
    const target = items[it.i]
    if (target)
      map.set(target.url, {
        score: Math.max(0, Math.min(100, Number(it.score) || 0)),
        reason: it.reason ?? ''
      })
  }
  return map
}
