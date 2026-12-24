import { app, ipcMain, net, shell } from 'electron'
import type { BrowserWindow } from 'electron'
import type {
  AccountStatus,
  AppState,
  AskRequest,
  ChatMessage,
  Feedback,
  GuardState,
  LLMSettings,
  PlayerMeta,
  PlayerState,
  SearchItem,
  SearchResult,
  SearchOrder,
  Settings,
  SourceConfig,
  IntentCard
} from '../shared/types'
import { hostPatternOf } from '../shared/sources'
import type { Store } from './store'
import type { RawItem, SourceManager, ViewBounds } from './sources'
import { Guard } from './guard'
import { LLMProvider, QnAService, scoreItems } from './llm'
import { accountStatus, openLoginWindow } from './auth'

export interface AppCtx {
  win: BrowserWindow
  store: Store
  sources: SourceManager
  qna: QnAService
  guard: Guard
  intent: IntentCard | null
  meta: PlayerMeta | null
  playerState: PlayerState | null
  currentSource: string | null
  llm: () => LLMProvider
  send: (channel: string, ...args: unknown[]) => void
}

/** 自定义源草稿 → 完整配置：补 id、默认白名单 */
function normalizeDraft(draft: SourceConfig): SourceConfig {
  const entry = draft.entry?.trim() ?? ''
  if (!entry.includes('{q}')) throw new Error('搜索地址必须包含 {q} 占位符')
  if (!draft.selectors?.card?.trim()) throw new Error('结果卡片选择器不能为空')
  const id = draft.id?.trim() || `src-${Date.now().toString(36)}`
  return {
    ...draft,
    id,
    kind: 'custom',
    name: draft.name?.trim() || id,
    enabled: draft.enabled !== false,
    entry,
    selectors: { ...draft.selectors, card: draft.selectors.card.trim() },
    allowedUrls: draft.allowedUrls?.length ? draft.allowedUrls : [hostPatternOf(entry)],
    partition: `persist:src-${id}`
  }
}

export function registerIpc(ctx: AppCtx): void {
  const { store, sources, qna, guard } = ctx

  // ---------- 状态 ----------

  ipcMain.handle('app:get-state', async (): Promise<AppState> => {
    const accounts: Record<string, AccountStatus> = {}
    for (const src of store.data.sources) {
      if (src.loginCookie) accounts[src.id] = await accountStatus(sources.sessionFor(src), src)
    }
    return {
      settings: store.data.settings,
      version: app.getVersion(),
      hasKey: !!store.getApiKey(),
      keyMasked: store.maskKey(),
      accounts,
      overrides: store.data.overrides,
      recent: store.data.recent
    }
  })

  ipcMain.handle('recent:clear', (): string[] => {
    store.clearRecent()
    return store.data.recent
  })

  ipcMain.handle('recent:list', (): string[] => store.data.recent)

  // ---------- 更新：默认 GitHub Releases API，可在设置里换成任意可访问的 JSON 源 ----------

  const parseVer = (v: string): number[] =>
    String(v).replace(/^v/i, '').split('.').map((n) => parseInt(n, 10) || 0).slice(0, 3)
  const isNewer = (latest: string, current: string): boolean => {
    const a = parseVer(latest)
    const b = parseVer(current)
    for (let i = 0; i < 3; i++) {
      const x = a[i] ?? 0
      const y = b[i] ?? 0
      if (x !== y) return x > y
    }
    return false
  }

  ipcMain.handle('update:check', async () => {
    const current = app.getVersion()
    const feed = (store.data.settings.updateFeed || '').trim()
    try {
      let latest = ''
      let url = ''
      let notes = ''
      if (feed) {
        const r = await net.fetch(feed, { headers: { Accept: 'application/json' } })
        if (!r.ok) return { current, error: `更新源返回 ${r.status}` }
        const j = (await r.json()) as { version?: string; url?: string; notes?: string }
        latest = String(j.version ?? '').replace(/^v/i, '')
        url = String(j.url ?? '')
        notes = String(j.notes ?? '')
      } else {
        // 默认走 GitHub 镜像站（国内可访问），失败再回退直连
        const apiPath = 'https://api.github.com/repos/xiaohui-gray/Gray-s-aserch-assistant/releases/latest'
        const bases = [
          'https://gh-proxy.com/',
          'https://gh-proxy.org/',
          ''
        ]
        type Rel = {
          tag_name?: string
          body?: string
          html_url?: string
          assets?: { name: string; browser_download_url: string }[]
        }
        let j: Rel | null = null
        let mirror = ''
        let lastErr = ''
        for (const base of bases) {
          try {
            const r = await net.fetch(base + apiPath, {
              headers: { Accept: 'application/vnd.github+json', 'User-Agent': 'hui-search-assistant' }
            })
            if (!r.ok) {
              lastErr = `HTTP ${r.status}`
              continue
            }
            j = (await r.json()) as Rel
            mirror = base
            break
          } catch (e) {
            lastErr = (e as Error).message
          }
        }
        if (!j) return { current, error: `更新检查失败：${lastErr}（可在设置里填写更新源）` }
        latest = String(j.tag_name ?? '').replace(/^v/i, '')
        notes = String(j.body ?? '').slice(0, 1200)
        const assets = j.assets ?? []
        const a =
          assets.find((x) => /setup.*\.exe$/i.test(x.name)) ||
          assets.find((x) => /\.exe$/i.test(x.name)) ||
          assets.find((x) => /\.zip$/i.test(x.name))
        const direct = a?.browser_download_url ?? String(j.html_url ?? '')
        // 镜像代理下载（只代理 github.com 的地址）
        url = mirror && /^https:\/\/(github\.com|raw\.githubusercontent\.com)\//i.test(direct) ? mirror + direct : direct
      }
      return { current, latest, url, notes, hasUpdate: !!latest && isNewer(latest, current) }
    } catch (err) {
      return { current, error: (err as Error).message }
    }
  })

  ipcMain.handle('update:open', async (_e, url: string) => {
    await shell.openExternal(String(url))
    return true
  })

  // ---------- 搜索：隐藏抓取 → L2 折叠 → [L3 打分] ----------

  ipcMain.handle(
    'search:run',
    async (_e, query: string, goal?: string, order?: SearchOrder): Promise<SearchResult & { guard: GuardState }> => {
      const q = query.trim()
      if (!q) throw new Error('搜索词为空')
      store.addRecent(q)
      ctx.intent = { query: q, goal: goal?.trim() || undefined, createdAt: Date.now() }
      if (!guard.state().active) guard.start(store.data.settings.budgetMinutes)
      const settings = store.data.settings
      const parts = settings.partitions.filter((p) => (settings.activePartitions ?? []).includes(p.id))
      const activeParts = parts.length ? parts : settings.partitions.slice(0, 1)
      const sortOrder: SearchOrder = order ?? settings.order
      const enabled = store.data.sources.filter((s) => s.enabled)
      ctx.send('search:progress', { source: '*', status: 'start', total: enabled.length })

      const outcomes = await Promise.all(
        enabled.map(async (src) => {
          const prog = (status: string, extra: Record<string, unknown> = {}) =>
            ctx.send('search:progress', { source: src.id, status, ...extra })
          try {
            const r = await sources.search(src, q, null, sortOrder)
            prog(r.challenge ? 'challenge' : r.items.length ? 'done' : 'empty', { count: r.items.length })
            return { src, items: r.items, challenge: r.challenge, error: r.error }
          } catch (err) {
            prog('error', { message: (err as Error).message })
            return { src, items: [] as RawItem[], challenge: false, error: (err as Error).message }
          }
        })
      )

      let items: SearchItem[] = outcomes.flatMap((o) =>
        o.items.map((it, i) => ({
          ...it,
          id: `${o.src.id}:${i}:${it.url}`,
          source: o.src.id,
          sourceName: o.src.name
        }))
      )
      const seen = new Set<string>()
      items = items.filter((it) => (seen.has(it.url) ? false : (seen.add(it.url), true)))

      // 严格模式：只保留投稿分区属于所选分区的视频（网页搜索的 tids 已被 B站 下线，改用搜索 API 取 bvid 集合求交集）
      if (settings.filterMode === 'strict') {
        const tidsList = Array.from(
          new Set(activeParts.map((p) => p.tids).filter((t): t is number => typeof t === 'number'))
        )
        const unlimited = activeParts.some((p) => p.tids == null)
        if (tidsList.length && !unlimited) {
          const bili = enabled.find((s) => s.id === 'bilibili')
          ctx.send('search:progress', { source: 'partition', status: 'running' })
          if (bili) {
            const sets = await Promise.all(tidsList.map((t) => sources.bvidSet(bili, q, t)))
            const allowed = new Set<string>()
            sets.forEach((s) => s.forEach((b) => allowed.add(b)))
            const bv = (url: string): string => (url.match(/BV[0-9A-Za-z]{10}/) ?? [''])[0]
            items = items.filter((it) => it.source !== 'bilibili' || allowed.has(bv(it.url)))
            ctx.send('search:progress', { source: 'partition', status: 'done', count: items.length })
          }
        }
      }

      // L2：关键词降权（命中一个 -45 权重，排到后面；不直接隐藏）
      const kws = Array.from(new Set(activeParts.flatMap((p) => p.keywords).map((k) => k.trim()).filter(Boolean)))
      for (const it of items) {
        const hay = `${it.title} ${it.author ?? ''}`
        const hits = kws.filter((k) => hay.includes(k))
        it.weight = Math.max(0, 100 - 45 * hits.length)
        if (hits.length) it.keywordHits = hits
      }

      // L3：LLM 整页打分（有 Key 且开启时）
      const provider = ctx.llm()
      let llm = false
      if (settings.llm.filterEnabled && provider.available && items.length > 0) {
        ctx.send('search:progress', { source: 'llm', status: 'running' })
        try {
          const scores = await scoreItems(provider, q, ctx.intent.goal, items)
          for (const it of items) {
            const s = scores.get(it.url)
            if (!s) continue
            it.score = s.score
            it.reason = s.reason
          }
          llm = true
          ctx.send('search:progress', { source: 'llm', status: 'done' })
        } catch (err) {
          ctx.send('search:progress', { source: 'llm', status: 'error', message: (err as Error).message })
        }
      }

      // 折叠规则：LLM 开启时「完全无关（<40 分）」才折叠；关闭时只有「命中 2 个以上关键词（权重 ≤10）」才折叠
      for (const it of items) {
        const hits = it.keywordHits?.length ?? 0
        if (llm) {
          if (it.score !== undefined && it.score < 40) {
            it.hidden = true
            it.hideReason = `LLM 判定无关（${it.score} 分）：${it.reason ?? ''}`
          }
        } else if (it.weight !== undefined && it.weight <= 10) {
          it.hidden = true
          it.hideReason = `关键词命中：${it.keywordHits!.join('、')}`
        }
      }

      // 排序：有效分 = LLM 分（没有则 100） - 关键词惩罚；折叠项排最后
      const eff = (it: SearchItem): number => (it.score !== undefined ? it.score : 100) - 45 * (it.keywordHits?.length ?? 0)
      items.sort((a, b) => {
        if (!!a.hidden !== !!b.hidden) return a.hidden ? 1 : -1
        return eff(b) - eff(a)
      })

      return {
        items,
        hiddenCount: items.filter((i) => i.hidden).length,
        llm,
        guard: guard.state(),
        sources: outcomes.map((o) => ({
          source: o.src.id,
          name: o.src.name,
          ok: !o.error && !o.challenge,
          count: o.items.length,
          challenge: o.challenge || undefined,
          error: o.error && !o.challenge ? o.error : undefined
        }))
      }
    }
  )

  ipcMain.handle('feedback:hide', (_e, fb: Feedback): void => {
    store.data.feedback.push(fb)
    store.save()
  })

  // ---------- 播放 / 视图 ----------

  ipcMain.handle('player:open', async (_e, payload: { source: string; url: string }) => {
    const src = store.source(payload.source)
    if (!src) throw new Error('未知的检索源')
    ctx.currentSource = src.id
    ctx.meta = null
    ctx.playerState = null
    await sources.openPlayer(src, payload.url, store.data.overrides[src.id] ?? [])
    return true
  })

  ipcMain.handle('player:close', (): void => {
    sources.hideActive()
    ctx.currentSource = null
  })

  ipcMain.handle('view:set-bounds', (_e, b: ViewBounds): void => {
    sources.setBounds(b)
  })

  ipcMain.handle('view:show', (_e, sourceId: string): void => {
    sources.showActive(sourceId)
  })

  ipcMain.handle('view:vis', (_e, on: boolean): void => {
    sources.setVisibleForActive(!!on)
  })

  ipcMain.handle('player:capture', (): Promise<string | null> => sources.capture())

  ipcMain.handle('player:fullscreen', (_e, on: boolean): boolean => {
    sources.setWindowFullscreen(!!on)
    return sources.isFullscreen()
  })

  ipcMain.handle('player:fullscreen-state', (): boolean => sources.isFullscreen())

  ipcMain.handle('picker:start', async (): Promise<string | null> => {
    const sel = await sources.runPicker()
    const id = ctx.currentSource
    if (sel && id) {
      const list = [...(store.data.overrides[id] ?? []), sel]
      store.data.overrides[id] = list
      store.save()
      sources.sendOverrides(id, list)
    }
    return sel ?? null
  })

  ipcMain.handle('picker:undo', async (): Promise<string[]> => {
    const id = ctx.currentSource
    if (!id) return []
    const list = [...(store.data.overrides[id] ?? [])]
    list.pop()
    store.data.overrides[id] = list
    store.save()
    sources.sendOverrides(id, list)
    await sources.reloadActive()
    return list
  })

  // ---------- LLM 问答 ----------

  ipcMain.handle('llm:ask', async (_e, req: AskRequest): Promise<{ ok: boolean; error?: string }> => {
    const provider = ctx.llm()
    if (!provider.available) return { ok: false, error: 'no-key' }
    const question = req.question.trim() || '请读出画面中的文字（板书、PPT、字幕），并用两三句话解释这段内容在讲什么。'
    const key = ctx.meta ? `${ctx.meta.source}:${ctx.meta.id}` : `global:${ctx.currentSource ?? ''}`
    let image: string | undefined
    if (req.withImage) {
      image = (await sources.capture()) ?? undefined
      if (!image) return { ok: false, error: 'no-view' }
    }
    const msgs = qna.build({ key, question, image, intent: ctx.intent, meta: ctx.meta, state: ctx.playerState })
    let full = ''
    try {
      full = await provider.run(msgs, {
        model: image ? provider.modelFor('vision') : provider.modelFor('chat'),
        onDelta: (d) => ctx.send('llm:chunk', d)
      })
    } catch (err) {
      const message = (err as Error).message
      ctx.send('llm:error', message)
      return { ok: false, error: message }
    }
    qna.push(
      key,
      { role: 'user', mode: image ? 'vision' : 'text', content: question, atSec: ctx.playerState?.currentTime },
      { role: 'assistant', mode: 'text', content: full }
    )
    ctx.send('llm:done', { key, content: full })
    return { ok: true }
  })

  ipcMain.handle('llm:history', (_e, key: string): ChatMessage[] => qna.history(key))

  // ---------- 设置 ----------

  ipcMain.handle('settings:update', (_e, patch: Partial<Settings>): Settings => {
    store.updateSettings(patch)
    if (typeof patch.budgetMinutes === 'number') guard.resize(patch.budgetMinutes)
    return store.data.settings
  })

  ipcMain.handle('settings:set-key', (_e, key: string): { hasKey: boolean; keyMasked: string } => {
    store.setApiKey(key)
    return { hasKey: !!store.getApiKey(), keyMasked: store.maskKey() }
  })

  ipcMain.handle(
    'settings:test',
    async (_e, kind: 'text' | 'vision', draft?: { llm?: Partial<LLMSettings>; apiKey?: string }) => {
      const cfg: LLMSettings = { ...store.data.settings.llm, ...(draft?.llm ?? {}) }
      const p = new LLMProvider(cfg, draft?.apiKey || store.getApiKey())
      if (!p.available) return { ok: false, message: '缺少 API Key 或模型名' }
      try {
        if (kind === 'text') {
          const out = await p.run([{ role: 'user', content: '请只回复两个字：正常' }], { timeoutMs: 30_000 })
          return { ok: true, message: out.trim().slice(0, 80) || '(空回复)' }
        }
        const png =
          'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=='
        const out = await p.run(
          [
            {
              role: 'user',
              content: [
                { type: 'text', text: '这张图是什么颜色？只回答颜色名。' },
                { type: 'image_url', image_url: { url: png } }
              ]
            }
          ],
          { model: p.modelFor('vision'), timeoutMs: 30_000 }
        )
        return { ok: true, message: out.trim().slice(0, 80) || '(空回复)' }
      } catch (err) {
        return { ok: false, message: (err as Error).message }
      }
    }
  )

  // ---------- 检索源（内置 + 自定义） ----------

  ipcMain.handle('sources:list', (): SourceConfig[] => store.data.sources)

  ipcMain.handle('sources:upsert', (_e, draft: SourceConfig): SourceConfig[] => {
    if (draft.kind === 'custom') store.upsertSource(normalizeDraft(draft))
    else store.upsertSource(draft)
    return store.data.sources
  })

  ipcMain.handle('sources:remove', (_e, id: string): SourceConfig[] => {
    store.removeSource(id)
    return store.data.sources
  })

  ipcMain.handle(
    'sources:test',
    async (_e, draft: SourceConfig, query: string): Promise<{ count: number; challenge: boolean; items: RawItem[]; error?: string }> => {
      const src = normalizeDraft(draft)
      const r = await sources.search(src, query.trim() || 'test', null)
      return { count: r.items.length, challenge: r.challenge, items: r.items.slice(0, 5), error: r.error }
    }
  )

  ipcMain.handle('sources:pick-start', async (_e, draft: SourceConfig, query: string) => {
    const src = normalizeDraft(draft)
    return sources.pickCard(src, query.trim() || 'test')
  })

  ipcMain.handle('sources:pick-cancel', (): void => {
    sources.hideActive()
  })

  // ---------- 账号 ----------

  ipcMain.handle('accounts:login', async (_e, sourceId: string): Promise<AccountStatus> => {
    const src = store.source(sourceId)
    if (!src?.loginUrl || !src.loginCookie) throw new Error('该检索源不需要登录')
    const st = await openLoginWindow(ctx.win, src, sources.sessionFor(src))
    ctx.send('accounts:changed', { [sourceId]: st })
    return st
  })

  ipcMain.handle('accounts:logout', async (_e, sourceId: string): Promise<AccountStatus> => {
    const src = store.source(sourceId)
    if (!src) throw new Error('未知的检索源')
    const ses = sources.sessionFor(src)
    await ses.clearStorageData({ storages: ['cookies'] })
    const st = await accountStatus(ses, src)
    ctx.send('accounts:changed', { [sourceId]: st })
    return st
  })

  // ---------- 守卫 ----------

  ipcMain.handle('guard:extend', (): GuardState => guard.extend())
  ipcMain.handle('guard:end', (): GuardState => guard.end())
  ipcMain.handle('guard:state', (): GuardState => guard.state())

  // ---------- 页面 → 壳（经 preload 的 contextBridge） ----------

  ipcMain.on('ls:exit-fullscreen', () => {
    sources.setWindowFullscreen(false)
  })

  ipcMain.on('ls:player-state', (e, s: PlayerState) => {
    const id = sources.sourceOf(e.sender.id)
    if (!id) return
    ctx.playerState = s
    ctx.send('view:event', { type: 'state', source: id, state: s })
  })

  ipcMain.on('ls:player-meta', (e, m: Omit<PlayerMeta, 'source'>) => {
    const id = sources.sourceOf(e.sender.id)
    if (!id) return
    ctx.meta = { ...m, source: id }
    ctx.send('view:event', { type: 'meta', source: id, meta: ctx.meta })
  })

  ipcMain.on('ls:player-eplist', (e, d: { title?: string; items?: { title: string; url: string; current: boolean }[] }) => {
    const id = sources.sourceOf(e.sender.id)
    if (!id) return
    ctx.send('view:event', { type: 'eplist', source: id, title: d?.title, items: d?.items ?? [] })
  })

  ipcMain.on('ls:hide-element', (e, sel: string) => {
    const id = sources.sourceOf(e.sender.id)
    if (!id || !sel) return
    const list = [...(store.data.overrides[id] ?? []), sel]
    store.data.overrides[id] = list
    store.save()
    sources.sendOverrides(id, list)
  })
}
