import './style.css'
import type {
  AppState,
  ChatMessage,
  EplistItem,
  GuardState,
  IntentCard,
  PlayerMeta,
  PlayerState,
  PartitionConfig,
  QuickAction,
  SearchItem,
  SearchResult,
  SearchOrder,
  SelectorGuess,
  SourceConfig,
  ViewEvent
} from '../../shared/types'

declare global {
  interface Window {
    ls: {
      invoke<T = unknown>(channel: string, ...args: unknown[]): Promise<T>
      on(channel: string, listener: (...args: unknown[]) => void): () => void
    }
  }
}
export {}

// ---------- 工具 ----------

const invoke = window.ls.invoke
const $ = <T extends HTMLElement = HTMLElement>(sel: string): T => document.querySelector(sel) as T
const input = (sel: string): HTMLInputElement => $<HTMLInputElement>(sel)
type FieldEl = HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement
const val = (sel: string): string => $<FieldEl>(sel).value.trim()
const fmtClock = (ms: number): string => {
  const s = Math.max(0, Math.floor(ms / 1000))
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`
}

type PageId = 'search' | 'results' | 'player' | 'view' | 'settings'

const S = {
  state: null as AppState | null,
  sources: [] as SourceConfig[],
  results: [] as SearchItem[],
  shown: 10,
  expandedHidden: false,
  intent: null as IntentCard | null,
  guard: null as GuardState | null,
  sessionStart: 0,
  watched: 0,
  stopShownFor: 0,
  reminderShownFor: 0,
  meta: null as PlayerMeta | null,
  playerState: null as PlayerState | null,
  currentSource: null as string | null,
  page: 'search' as PageId,
  streaming: false,
  viewSource: null as string | null,
  draftId: '',
  playerFullscreen: false,
  eplistTitle: '',
  eplistItems: [] as EplistItem[],
  eplistExpanded: false,
  lastQuery: '',
  lastGoal: '',
  order: 'totalrank' as SearchOrder,
  partsDraft: [] as PartitionConfig[],
  activePartsDraft: [] as string[],
  filterModeDraft: 'loose' as 'strict' | 'loose'
}

// ---------- 页面切换 ----------

function pushBounds(slotSel: string): void {
  const el = $(slotSel)
  if (!el) return
  const r = el.getBoundingClientRect()
  void invoke('view:set-bounds', {
    x: Math.round(r.left),
    y: Math.round(r.top),
    width: Math.round(r.width),
    height: Math.round(r.height)
  })
}

function showPage(id: PageId): void {
  S.page = id
  for (const p of ['search', 'results', 'player', 'view', 'settings'] as PageId[])
    $(`#page-${p}`).classList.toggle('hidden', p !== id)
  // 顶栏常驻；主界面（搜索页）只保留设置入口
  $('#topbar').classList.remove('hidden')
  $('#btn-home').classList.toggle('hidden', id === 'search')
  $('#intent-chip').classList.toggle('hidden', id === 'search' || !S.intent)
  if (id !== 'player') {
    S.playerFullscreen = false
    setFullscreenLabel()
  }
  if (id === 'player') pushBounds('#view-slot')
  else if (id === 'view') pushBounds('#view-slot-2')
  else if (S.currentSource) {
    void invoke('player:close')
  }
  if (id === 'settings') fillSettingsForm()
  if (id === 'search') void refreshRecent()
}

window.addEventListener('resize', () => {
  if (S.page === 'player') pushBounds('#view-slot')
  if (S.page === 'view') pushBounds('#view-slot-2')
})
for (const sel of ['#view-slot', '#view-slot-2']) {
  const el = $(sel)
  if (el && 'ResizeObserver' in window) new ResizeObserver(() => pushBounds(sel)).observe(el)
}

// ---------- toast / modal ----------

let toastTimer: number | undefined
function toast(msg: string): void {
  const t = $('#toast')
  t.textContent = msg
  t.classList.remove('hidden')
  clearTimeout(toastTimer)
  toastTimer = window.setTimeout(() => t.classList.add('hidden'), 2600)
}

function modal(build: (box: HTMLDivElement, close: (result?: unknown) => void) => void): Promise<unknown> {
  return new Promise((resolve) => {
    const m = $('#modal')
    const box = $('#modal-box') as HTMLDivElement
    box.innerHTML = ''
    // 原生视频视图在渲染层之上：弹窗期间临时隐藏它，否则弹窗会被盖住
    const hideView = S.page === 'player' && !!S.currentSource
    if (hideView) void invoke('view:vis', false)
    const close = (result?: unknown): void => {
      m.classList.add('hidden')
      box.innerHTML = ''
      if (hideView) void invoke('view:vis', true)
      resolve(result)
    }
    build(box, close)
    m.classList.remove('hidden')
  })
}

function confirmDialog(title: string, body: string, okText = '确定'): Promise<boolean> {
  return modal((box, close) => {
    box.innerHTML = `<h3>${title}</h3><p>${body}</p>`
    const row = document.createElement('div')
    row.className = 'actions'
    const no = document.createElement('button')
    no.className = 'btn'
    no.textContent = '取消'
    no.onclick = () => close(false)
    const yes = document.createElement('button')
    yes.className = 'btn primary'
    yes.textContent = okText
    yes.onclick = () => close(true)
    row.append(no, yes)
    box.append(row)
  }) as Promise<boolean>
}

// ---------- 状态加载 ----------

async function loadState(): Promise<void> {
  S.state = await invoke<AppState>('app:get-state')
  S.sources = await invoke<SourceConfig[]>('sources:list')
  renderSourceChips()
  renderRecent(S.state.recent)
  renderQnaSetup()
  renderQuickActions()
  S.order = S.state.settings.order
  ;($('#results-order') as HTMLSelectElement).value = S.order
  updateLlmBtn()
}

/** 从主进程刷新最近搜索（轻量，不触发账号网络检查） */
async function refreshRecent(): Promise<void> {
  const items = await invoke<string[]>('recent:list')
  if (S.state) S.state.recent = items
  renderRecent(items)
}

/** 最近搜索：点击即重新搜索；最多 10 条 */
function renderRecent(items: string[]): void {
  const wrap = $('#recent')
  const list = $('#recent-list')
  wrap.classList.toggle('hidden', items.length === 0)
  list.innerHTML = ''
  for (const q of items) {
    const chip = document.createElement('button')
    chip.type = 'button'
    chip.className = 'chip recent-chip'
    chip.textContent = q
    chip.title = `再次搜索：${q}`
    chip.onclick = () => {
      input('#search-input').value = q
      void runSearch()
    }
    list.append(chip)
  }
}

function accountLabel(src: SourceConfig): string {
  const st = S.state?.accounts[src.id]
  if (!src.loginCookie) return ''
  if (st?.loggedIn) return st.nickname ? `已登录 · ${st.nickname}` : '已登录'
  return '游客'
}

function renderSourceChips(): void {
  const box = $('#source-chips')
  box.innerHTML = ''
  for (const src of S.sources.filter((s) => s.enabled)) {
    const chip = document.createElement('span')
    chip.className = 'chip'
    chip.textContent = `${src.name}${accountLabel(src) ? ' · ' + accountLabel(src) : ''}`
    box.append(chip)
  }
}

// ---------- 搜索 ----------

const progressText = new Map<string, string>()

function setProgress(text: string): void {
  $('#results-progress').textContent = text
}

async function runSearch(orderOverride?: SearchOrder): Promise<void> {
  const q = val('#search-input') || S.lastQuery
  if (!q) return
  const goal = val('#search-goal') || S.lastGoal
  S.lastQuery = q
  S.lastGoal = goal
  const order: SearchOrder = orderOverride ?? S.order
  S.order = order
  ;($('#results-order') as HTMLSelectElement).value = order
  updateLlmBtn()
  S.intent = { query: q, goal: goal || undefined, createdAt: Date.now() }
  S.results = []
  S.shown = 10
  S.expandedHidden = false
  progressText.clear()
  showPage('results')
  $('#results-query').textContent = q + (goal ? ` —— ${goal}` : '')
  $('#intent-chip').textContent = `🎯 ${q}`
  setProgress('正在搜索…')
  renderResults()
  try {
    const r = await invoke<SearchResult & { guard: GuardState }>('search:run', q, goal, order)
    S.results = r.items
    if (r.guard.active && !S.sessionStart) S.sessionStart = Date.now()
    S.guard = r.guard
    renderResults()
    void refreshRecent()
  } catch (err) {
    toast(`搜索失败：${(err as Error).message}`)
    setProgress('')
  }
}

function updateLlmBtn(): void {
  const on = !!S.state?.settings.llm.filterEnabled
  const btn = $('#results-llm')
  btn.textContent = on ? 'LLM 评估：开' : 'LLM 评估：关'
  btn.classList.toggle('primary', on)
}

function updateModeBtn(): void {
  const mode = S.state?.settings.filterMode === 'strict' ? 'strict' : 'loose'
  const btn = $('#results-mode')
  btn.textContent = mode === 'strict' ? '严格模式' : '宽松模式'
  btn.title =
    mode === 'strict'
      ? '严格模式：只保留所选 B站 分区的视频'
      : '宽松模式：不限 B站 分区，只用关键词降权过滤'
}

async function rerunSearch(): Promise<void> {
  input('#search-input').value = S.lastQuery
  input('#search-goal').value = S.lastGoal
  await runSearch()
}

$('#results-order').addEventListener('change', async () => {
  const v = ($('#results-order') as HTMLSelectElement).value as SearchOrder
  await invoke('settings:update', { order: v })
  if (S.state) S.state.settings.order = v
  await rerunSearch()
})

$('#results-llm').addEventListener('click', async () => {
  const next = !S.state?.settings.llm.filterEnabled
  await invoke('settings:update', { llm: { ...S.state!.settings.llm, filterEnabled: next } })
  if (S.state) S.state.settings.llm.filterEnabled = next
  updateLlmBtn()
  await rerunSearch()
})

$('#results-mode').addEventListener('click', async () => {
  const cur = S.state?.settings.filterMode === 'strict' ? 'strict' : 'loose'
  const next = cur === 'strict' ? 'loose' : 'strict'
  await invoke('settings:update', { filterMode: next })
  if (S.state) S.state.settings.filterMode = next
  updateModeBtn()
  await rerunSearch()
})

$('#btn-check-update').addEventListener('click', async () => {
  const st = $('#update-status')
  st.textContent = '检查中…'
  const r = await invoke<{
    current: string
    latest?: string
    url?: string
    notes?: string
    hasUpdate?: boolean
    error?: string
  }>('update:check')
  if (r.error) {
    st.textContent = '检查失败：' + r.error
    return
  }
  if (!r.hasUpdate) {
    st.textContent = `已是最新版（${r.current}）`
    return
  }
  st.textContent = `发现新版本 ${r.latest}`
  const ok = confirm(
    `发现新版本 ${r.latest}（当前 ${r.current}）\n\n${(r.notes || '').slice(0, 500)}\n\n点击“确定”打开下载页`
  )
  if (ok && r.url) await invoke('update:open', r.url)
})

window.ls.on('search:progress', (p) => {
  const ev = p as { source: string; status: string; count?: number; message?: string }
  if (ev.source === '*') return
  const name = ev.source === 'llm' ? 'LLM' : (S.sources.find((s) => s.id === ev.source)?.name ?? ev.source)
  const text =
    ev.status === 'done'
      ? `${ev.count ?? 0} 条`
      : ev.status === 'empty'
        ? '0 条'
        : ev.status === 'challenge'
          ? '需要验证'
          : ev.status === 'error'
            ? `失败：${ev.message ?? ''}`
            : ev.status === 'running'
              ? '评估相关性…'
              : ev.status
  progressText.set(ev.source, text)
  setProgress(Array.from(progressText.entries()).map(([k, v]) => `${k === 'llm' ? 'LLM' : (S.sources.find((s) => s.id === k)?.name ?? k)}：${v}`).join(' · '))
  if (S.results.length === 0 && ev.status === 'challenge') renderChallengeEntry(ev.source)
})

function renderChallengeEntry(sourceId: string): void {
  const box = $('#results-sources')
  box.innerHTML = ''
  const chip = document.createElement('span')
  chip.className = 'chip'
  const src = S.sources.find((s) => s.id === sourceId)
  chip.innerHTML = `${src?.name ?? sourceId} 要求验证 → <button class="btn-link">去完成验证</button>`
  chip.querySelector('button')?.addEventListener('click', () => openChallenge(sourceId))
  box.append(chip)
  const list = $('#results-list')
  list.innerHTML = ''
  const empty = document.createElement('div')
  empty.className = 'empty'
  empty.textContent = '平台弹出了人机验证。完成一次即可，之后会记住。'
  list.append(empty)
}

async function openChallenge(sourceId: string): Promise<void> {
  S.viewSource = sourceId
  $('#view-message').textContent = '在下方完成平台验证，然后点「我已完成，重试」'
  $('#view-done').classList.remove('hidden')
  showPage('view')
  pushBounds('#view-slot-2')
  await invoke('view:show', sourceId)
}

function scoreClass(score: number): string {
  return score >= 60 ? 'good' : score >= 40 ? 'mid' : 'bad'
}

function renderResults(): void {
  const list = $('#results-list')
  list.innerHTML = ''
  const visible = S.results.filter((i) => !i.hidden)
  const hidden = S.results.filter((i) => i.hidden)
  const shown = S.expandedHidden ? [...visible, ...hidden] : visible.slice(0, S.shown)

  if (!shown.length) {
    const empty = document.createElement('div')
    empty.className = 'empty'
    empty.textContent = S.results.length ? '全部结果都被过滤掉了。可在下方展开查看被隐藏的条目。' : '正在等待结果…'
    list.append(empty)
  }
  for (const it of shown) list.append(renderCard(it))

  const fold = $('#hidden-fold')
  if (hidden.length && !S.expandedHidden) {
    fold.classList.remove('hidden')
    fold.textContent = `已隐藏 ${hidden.length} 条（点击展开）`
  } else fold.classList.add('hidden')

  const more = $('#load-more')
  if (!S.expandedHidden && visible.length > S.shown) more.classList.remove('hidden')
  else more.classList.add('hidden')

  // 平台状态芯片
  const chips = $('#results-sources')
  chips.innerHTML = ''
  const bySource = new Map<string, SearchItem[]>()
  for (const it of S.results) bySource.set(it.source, [...(bySource.get(it.source) ?? []), it])
  for (const src of S.sources.filter((s) => s.enabled)) {
    const items = bySource.get(src.id) ?? []
    const chip = document.createElement('span')
    chip.className = 'chip'
    chip.textContent = `${src.name} ${items.length ? `${items.filter((i) => !i.hidden).length}/${items.length} 条` : ''}`
    chips.append(chip)
  }
  if (S.results.length && S.results.some((i) => i.score !== undefined)) {
    const chip = document.createElement('span')
    chip.className = 'chip'
    chip.textContent = '已按 LLM 相关性排序'
    chips.append(chip)
  }
}

function renderCard(it: SearchItem): HTMLElement {
  const card = document.createElement('div')
  card.className = 'card-item' + (it.hidden ? ' folded' : '')
  if (it.cover) {
    const thumb = document.createElement('div')
    thumb.className = 'card-thumb'
    const img = document.createElement('img')
    img.src = it.cover
    img.alt = ''
    img.loading = 'lazy'
    img.referrerPolicy = 'no-referrer'
    img.onerror = () => thumb.classList.add('noimg')
    thumb.append(img)
    card.append(thumb)
  }
  const main = document.createElement('div')
  main.className = 'card-main'
  const title = document.createElement('div')
  title.className = 'card-title'
  title.textContent = it.title || '(无标题)'
  title.title = it.title
  const meta = document.createElement('div')
  meta.className = 'card-meta'
  meta.textContent = [it.sourceName, it.author, it.duration, it.plays ? `▶ ${it.plays}` : '', it.date]
    .filter(Boolean)
    .join(' · ')
  main.append(title, meta)
  if (it.desc && !it.hidden) {
    const desc = document.createElement('div')
    desc.className = 'card-desc muted small'
    desc.textContent = it.desc.slice(0, 80)
    main.append(desc)
  }
  if (it.hidden) {
    const reason = document.createElement('div')
    reason.className = 'card-reason low'
    reason.textContent = it.hideReason ?? it.reason ?? ''
    main.append(reason)
  } else {
    if (it.keywordHits?.length) {
      const reason = document.createElement('div')
      reason.className = 'card-reason low'
      reason.textContent = `关键词降权：${it.keywordHits.join('、')}`
      main.append(reason)
    }
    if (it.reason) {
      const reason = document.createElement('div')
      reason.className = 'card-reason'
      reason.textContent = `AI 相关度：${it.reason}`
      main.append(reason)
    }
  }
  card.append(main)
  if (it.score !== undefined) {
    const sc = document.createElement('span')
    sc.className = `score ${scoreClass(it.score)}`
    sc.textContent = String(it.score)
    card.append(sc)
  }
  if (!it.hidden) {
    const no = document.createElement('button')
    no.className = 'btn small ghost'
    no.textContent = '不相关'
    no.title = '标记为不相关并折叠'
    no.onclick = (e) => {
      e.stopPropagation()
      void invoke('feedback:hide', { source: it.source, author: it.author, title: it.title, at: Date.now() })
      it.hidden = true
      it.hideReason = '你标记为不相关'
      renderResults()
    }
    card.append(no)
  }
  if (!it.hidden) card.onclick = () => void openItem(it)
  return card
}

$('#hidden-fold').addEventListener('click', () => {
  S.expandedHidden = !S.expandedHidden
  renderResults()
})
$('#load-more').addEventListener('click', () => {
  S.shown += 10
  renderResults()
})

async function openItem(it: SearchItem, confirmed = false): Promise<void> {
  if (!confirmed && it.score !== undefined && it.score < 40) {
    const ok = await confirmDialog('相关性较低', `这个视频与「${S.intent?.query ?? ''}」相关性只有 ${it.score} 分（${it.reason}）。确定要看？`, '仍要看')
    if (!ok) return
  }
  S.currentSource = it.source
  S.meta = { source: it.source, id: it.id, url: it.url, title: it.title, author: it.author }
  S.playerState = null
  S.watched++
  S.eplistTitle = ''
  S.eplistItems = []
  S.eplistExpanded = false
  renderEplist()
  $('#player-title').textContent = it.title
  $('#qna-messages').innerHTML = ''
  showPage('player')
  await invoke('player:open', { source: it.source, url: it.url })
  await loadQnaHistory()
}

// ---------- 视图事件（主进程 → 渲染层） ----------

window.ls.on('view:event', (p) => {
  const ev = p as ViewEvent
  if (ev.type === 'meta') {
    S.meta = ev.meta
    $('#player-title').textContent = ev.meta.title || $('#player-title').textContent
    void loadQnaHistory()
  } else if (ev.type === 'state') {
    S.playerState = ev.state
    $('#qna-hint').textContent = `进度 ${fmtClock(ev.state.currentTime * 1000)}`
  } else if (ev.type === 'open-video') {
    const known = S.results.find((r) => r.url === ev.url)
    if (known) void openItem(known, true)
    else
      void confirmDialog('不在结果列表里', '这个视频不在你本次的搜索结果里，可能是页面里漏网的推荐。确定要打开？', '打开').then((ok) => {
        if (!ok) return
        void invoke('player:open', { source: ev.source, url: ev.url })
      })
  } else if (ev.type === 'blocked') {
    toast('已拦截：这个链接不在本次学习范围内')
  } else if (ev.type === 'navigated' && ev.challenge && S.page === 'player') {
    toast('平台要求完成验证，请在画面中操作')
  } else if (ev.type === 'fullscreen') {
    S.playerFullscreen = ev.on
    setFullscreenLabel()
  } else if (ev.type === 'eplist') {
    S.eplistTitle = ev.title || '选集'
    S.eplistItems = ev.items
    renderEplist()
  }
})

/** 侧栏“选集”模块：来自页面 __INITIAL_STATE__ 的合集 / 分P 列表 */
function renderEplist(): void {
  const mod = $('#eplist-module')
  const box = $('#eplist-body')
  const items = S.eplistItems
  mod.classList.toggle('hidden', items.length < 2)
  if (items.length < 2) return
  $('#eplist-title').textContent = S.eplistTitle || '选集'
  $('#eplist-count').textContent = `${items.length} 集`
  const toggle = $('#eplist-toggle')
  toggle.textContent = S.eplistExpanded ? '收起' : '展开'
  box.classList.toggle('hidden', !S.eplistExpanded)
  if (!S.eplistExpanded) {
    box.innerHTML = ''
    return
  }
  box.innerHTML = ''
  items.forEach((it, i) => {
    const b = document.createElement('button')
    b.type = 'button'
    b.className = 'eplist-item' + (it.current ? ' active' : '')
    b.textContent = `${i + 1}. ${it.title || '(未命名)'}`
    b.title = it.title
    b.onclick = () => {
      if (it.current) return
      const source = S.currentSource ?? S.meta?.source
      if (!source) return
      void invoke('player:open', { source, url: it.url })
    }
    box.append(b)
  })
}

$('#eplist-toggle').addEventListener('click', () => {
  S.eplistExpanded = !S.eplistExpanded
  renderEplist()
})

// ---------- 播放页按钮 ----------

function setFullscreenLabel(): void {
  const btn = $('#btn-fullscreen')
  btn.textContent = S.playerFullscreen ? '⤢ 退出全屏' : '⛶ 全屏'
  btn.title = S.playerFullscreen ? '退出全屏（Esc）' : '全屏播放（Esc 退出）'
}

$('#btn-fullscreen').addEventListener('click', async () => {
  const next = !S.playerFullscreen
  // 状态以主进程窗口事件为准（enter/leave-full-screen 会回发 fullscreen 事件）
  await invoke('player:fullscreen', next)
  // 兜底：若事件未及时到达，500ms 后按返回值校正
  window.setTimeout(async () => {
    const actual = await invoke<boolean>('player:fullscreen-state')
    if (actual !== S.playerFullscreen) {
      S.playerFullscreen = actual
      setFullscreenLabel()
    }
  }, 500)
})

$('#btn-back').addEventListener('click', () => {
  showPage('results')
})
$('#btn-hide').addEventListener('click', async () => {
  toast('在视频区域移动鼠标，点击要隐藏的元素（Esc 取消）')
  const sel = await invoke<string | null>('picker:start')
  toast(sel ? `已隐藏：${sel}` : '已取消')
})
$('#btn-undo-hide').addEventListener('click', async () => {
  const list = await invoke<string[]>('picker:undo')
  toast(list.length ? `已撤销，剩余 ${list.length} 条自定义隐藏规则` : '没有可撤销的隐藏规则')
})

// ---------- 问答 ----------

function qnaKey(): string {
  return S.meta ? `${S.meta.source}:${S.meta.id}` : `global:${S.currentSource ?? ''}`
}

function renderQnaSetup(): void {
  const box = $('#qna-nosetup')
  if (S.state?.hasKey) {
    box.classList.add('hidden')
    return
  }
  box.classList.remove('hidden')
  box.innerHTML = '尚未配置大模型 API Key，问答不可用（搜索、过滤、净化播放不受影响）。<button class="btn-link">去设置</button>'
  box.querySelector('button')?.addEventListener('click', () => showPage('settings'))
}

type Pending = { el: HTMLElement }

function addMessage(m: ChatMessage, streaming = false): Pending {
  const list = $('#qna-messages')
  const el = document.createElement('div')
  el.className = `msg ${m.role}${streaming ? ' streaming' : ''}`
  if (m.role === 'user') {
    const tag = document.createElement('span')
    tag.className = 'tag'
    tag.textContent = (m.mode === 'vision' ? '📷 问画面' : '提问') + (m.atSec ? ` @ ${fmtClock(m.atSec * 1000)}` : '')
    el.append(tag)
  }
  const body = document.createElement('span')
  body.textContent = m.content
  el.append(body)
  list.append(el)
  list.scrollTop = list.scrollHeight
  return { el }
}

async function loadQnaHistory(): Promise<void> {
  const list = $('#qna-messages')
  if (list.childElementCount) return
  const history = await invoke<ChatMessage[]>('llm:history', qnaKey())
  for (const m of history) addMessage(m)
}

async function ask(question: string, withImage: boolean): Promise<void> {
  if (!S.state?.hasKey) {
    showPage('settings')
    toast('请先在设置里填写 API Key')
    return
  }
  if (S.streaming) return
  const q = question.trim()
  if (!q && !withImage) return
  S.streaming = true
  const shownQ = q || '请读出画面中的文字（板书、PPT、字幕），并用两三句话解释这段内容在讲什么。'
  addMessage({ id: '', role: 'user', mode: withImage ? 'vision' : 'text', content: shownQ, atSec: S.playerState?.currentTime, createdAt: Date.now() })
  const pending = addMessage({ id: '', role: 'assistant', mode: 'text', content: '', createdAt: Date.now() }, true)
  const body = pending.el.querySelector('span:last-child') as HTMLElement
  const off = window.ls.on('llm:chunk', (d) => {
    body.textContent += String(d)
    const list = $('#qna-messages')
    list.scrollTop = list.scrollHeight
  })
  try {
    const r = await invoke<{ ok: boolean; error?: string }>('llm:ask', { question: q, withImage })
    if (!r.ok) {
      body.textContent =
        r.error === 'no-key' ? '⚠ 未配置 API Key' : r.error === 'no-view' ? '⚠ 当前没有可截图的画面' : `⚠ ${r.error ?? '请求失败'}`
    } else if (!body.textContent) body.textContent = '(模型没有返回内容)'
  } finally {
    off()
    pending.el.classList.remove('streaming')
    S.streaming = false
  }
}

$('#qna-form').addEventListener('submit', (e) => {
  e.preventDefault()
  const q = val('#qna-input')
  input('#qna-input').value = ''
  void ask(q, false)
})
/** 渲染问答快捷按钮（来自设置里的 quickActions，用户可自定义） */
function renderQuickActions(): void {
  const box = $('#qna-actions')
  const actions = S.state?.settings.quickActions ?? []
  box.innerHTML = ''
  for (const a of actions) {
    const btn = document.createElement('button')
    btn.type = 'button'
    btn.className = 'btn small'
    btn.textContent = a.label || '快捷提问'
    const hint = a.mode === 'image' ? '截图提问（Alt+Q）' : a.prompt
    btn.title = hint
    btn.onclick = () => {
      if (a.mode === 'image') void ask(a.prompt || '', true)
      else if (a.mode === 'insert') {
        const inp = input('#qna-input')
        inp.value = a.prompt
        inp.focus()
        inp.setSelectionRange(inp.value.length, inp.value.length)
      } else void ask(a.prompt, false)
    }
    box.append(btn)
  }
  if (!actions.some((a) => a.mode === 'image')) {
    // 没有截图类快捷按钮时，保留一个最小的问画面入口
    const btn = document.createElement('button')
    btn.type = 'button'
    btn.className = 'btn small'
    btn.textContent = '📷 问画面'
    btn.title = '截图提问（Alt+Q）'
    btn.onclick = () => void ask('', true)
    box.append(btn)
  }
}
window.addEventListener('keydown', (e) => {
  if (e.altKey && e.key.toLowerCase() === 'q' && S.page === 'player') {
    e.preventDefault()
    void ask('', true)
  }
})

// ---------- 守卫计时 ----------

setInterval(() => {
  const g = S.guard
  const chip = $('#guard-timer')
  if (!g?.active || S.page === 'search') {
    chip.textContent = ''
    chip.classList.add('hidden')
    return
  }
  chip.classList.remove('hidden')
  const remain = g.deadline - Date.now()
  chip.textContent = `⏱ 剩余 ${fmtClock(remain)}`
  chip.className = 'chip timer' + (remain <= 0 ? ' stop' : remain <= 5 * 60_000 ? ' warn' : '')
  if (remain <= 5 * 60_000 && remain > 0 && S.reminderShownFor !== g.deadline) {
    S.reminderShownFor = g.deadline
    toast('还剩 5 分钟。本次的学习目标完成了吗？')
  }
  if (remain <= 0 && S.stopShownFor !== g.deadline) {
    S.stopShownFor = g.deadline
    void showStopDialog()
  }
}, 1000)

async function showStopDialog(): Promise<void> {
  const g = S.guard!
  await modal((box, close) => {
    box.innerHTML = `<h3>⏰ 本次学习时间到了</h3><p>已经用了 ${Math.round((Date.now() - S.sessionStart) / 60_000)} 分钟。目标完成了吗？</p>`
    const reason = document.createElement('input')
    reason.placeholder = g.hardStop ? '' : '若要延长，请写下理由…'
    reason.disabled = g.hardStop
    if (!g.hardStop) box.append(reason)
    const row = document.createElement('div')
    row.className = 'actions'
    const end = document.createElement('button')
    end.className = 'btn primary'
    end.textContent = '结束会话'
    end.onclick = () => close('end')
    const ext = document.createElement('button')
    ext.className = 'btn'
    ext.textContent = g.hardStop ? '已延长两次，不能再延长' : '延长 10 分钟'
    ext.disabled = g.hardStop
    ext.onclick = () => close(reason.value.trim() ? `extend:${reason.value.trim()}` : 'extend')
    row.append(end, ext)
    box.append(row)
  }).then(async (result) => {
    if (result === 'end') {
      await invoke('guard:end')
      const hidden = S.results.filter((i) => i.hidden).length
      await modal((box, close) => {
        box.innerHTML = `<h3>本次复盘</h3>`
        const stats = document.createElement('div')
        stats.className = 'stats'
        stats.innerHTML = `<div><b>${Math.round((Date.now() - S.sessionStart) / 60_000)}</b>分钟</div><div><b>${hidden}</b>条被过滤</div><div><b>${S.watched}</b>个视频</div>`
        const ok = document.createElement('button')
        ok.className = 'btn primary'
        ok.textContent = '回到搜索'
        ok.onclick = () => close()
        box.append(stats, ok)
      })
      S.guard = null
      S.sessionStart = 0
      S.watched = 0
      showPage('search')
      return
    }
    if (typeof result === 'string' && result.startsWith('extend')) {
      S.guard = await invoke<GuardState>('guard:extend')
      toast(`已延长，剩余 ${fmtClock(S.guard.deadline - Date.now())}`)
    }
  })
}

// ---------- 顶栏 ----------

$('#btn-home').addEventListener('click', () => {
  if (S.guard?.active && Date.now() > S.guard.deadline) {
    toast('时间已到，先结束或延长会话')
    return
  }
  showPage('search')
  input('#search-input').focus()
})
$('#btn-settings').addEventListener('click', () => {
  if (S.page === 'settings') showPage(S.results.length ? 'results' : 'search')
  else showPage('settings')
})
$('#search-form').addEventListener('submit', (e) => {
  e.preventDefault()
  void runSearch()
})

// ---------- 通用视图页 ----------

$('#view-done').addEventListener('click', () => {
  void runSearch()
})
$('#view-cancel').addEventListener('click', () => {
  void invoke('sources:pick-cancel')
  showPage('settings')
})

// ---------- 设置页 ----------

function fillSettingsForm(): void {
  const st = S.state
  if (!st) return
  input('#set-baseurl').value = st.settings.llm.baseUrl
  input('#set-model').value = st.settings.llm.model
  input('#set-model-vision').value = st.settings.llm.modelVision
  input('#set-model-filter').value = st.settings.llm.modelFilter
  input('#set-filter').checked = st.settings.llm.filterEnabled
  $('#key-status').textContent = st.hasKey ? `已保存 ${st.keyMasked}` : '未配置'
  input('#set-budget').value = String(st.settings.budgetMinutes)
  input('#set-update-feed').value = st.settings.updateFeed ?? ''
  $('#app-version').textContent = st.version || '—'
  S.partsDraft = st.settings.partitions.map((p) => ({ ...p, keywords: [...p.keywords] }))
  S.activePartsDraft = [...(st.settings.activePartitions ?? [])]
  S.filterModeDraft = st.settings.filterMode === 'strict' ? 'strict' : 'loose'
  ;($('#set-mode') as HTMLSelectElement).value = S.filterModeDraft
  ;($('#set-mode') as HTMLSelectElement).onchange = () => {
    S.filterModeDraft = ($('#set-mode') as HTMLSelectElement).value === 'strict' ? 'strict' : 'loose'
  }
  renderPartitions()
  S.order = st.settings.order
  ;($('#results-order') as HTMLSelectElement).value = st.settings.order
  updateLlmBtn()
  updateModeBtn()
  renderSourcesList()
  renderQuickSettings()
  renderAccounts()
}

/** 设置页：分区过滤（每个分区有 tids + 关键词标签） */
function renderPartitions(): void {
  const list = $('#partition-list')
  list.innerHTML = ''
  for (const p of S.partsDraft) {
    const row = document.createElement('div')
    row.className = 'partition-row'
    const head = document.createElement('div')
    head.className = 'partition-head'
    const active = document.createElement('label')
    active.className = 'part-active'
    active.title = '参与搜索'
    const cb = document.createElement('input')
    cb.type = 'checkbox'
    cb.checked = S.activePartsDraft.includes(p.id)
    cb.onchange = () => {
      if (cb.checked) {
        if (!S.activePartsDraft.includes(p.id)) S.activePartsDraft.push(p.id)
      } else {
        S.activePartsDraft = S.activePartsDraft.filter((id) => id !== p.id)
        if (!S.activePartsDraft.length) {
          S.activePartsDraft = [p.id]
          cb.checked = true
          toast('至少保留一个参与搜索的分区')
          return
        }
      }
    }
    active.append(cb, document.createTextNode(' 参与'))
    const name = document.createElement('input')
    name.className = 'part-name'
    name.placeholder = '分区名称'
    name.value = p.name
    name.oninput = () => {
      p.name = name.value
    }
    const tids = document.createElement('input')
    tids.className = 'part-tids'
    tids.type = 'number'
    tids.placeholder = 'tids（留空=不限）'
    tids.value = p.tids == null ? '' : String(p.tids)
    tids.oninput = () => {
      p.tids = tids.value.trim() === '' ? null : Number(tids.value) || null
    }
    const del = document.createElement('button')
    del.type = 'button'
    del.className = 'btn small ghost'
    del.textContent = '删除分区'
    del.onclick = () => {
      if (S.partsDraft.length <= 1) {
        toast('至少保留一个分区')
        return
      }
      S.partsDraft = S.partsDraft.filter((x) => x.id !== p.id)
      S.activePartsDraft = S.activePartsDraft.filter((id) => id !== p.id)
      if (!S.activePartsDraft.length) S.activePartsDraft = [S.partsDraft[0].id]
      renderPartitions()
    }
    head.append(active, name, tids, del)
    const tags = document.createElement('div')
    tags.className = 'tag-list'
    for (const k of p.keywords) {
      const tag = document.createElement('span')
      tag.className = 'tag'
      tag.textContent = k
      const x = document.createElement('button')
      x.type = 'button'
      x.className = 'tag-x'
      x.textContent = '×'
      x.title = '移除'
      x.onclick = () => {
        p.keywords = p.keywords.filter((v) => v !== k)
        renderPartitions()
      }
      tag.append(x)
      tags.append(tag)
    }
    const addInput = document.createElement('input')
    addInput.className = 'tag-input'
    addInput.placeholder = '添加关键词后回车'
    const addBtn = document.createElement('button')
    addBtn.type = 'button'
    addBtn.className = 'btn small'
    addBtn.textContent = '添加'
    const add = (): void => {
      const v = addInput.value.trim()
      if (!v) return
      if (!p.keywords.includes(v)) p.keywords.push(v)
      addInput.value = ''
      renderPartitions()
    }
    addBtn.onclick = add
    addInput.onkeydown = (e) => {
      if (e.key === 'Enter') {
        e.preventDefault()
        add()
      }
    }
    tags.append(addInput, addBtn)
    row.append(head, tags)
    list.append(row)
  }
}

$('#partition-add').addEventListener('click', () => {
  const id = `p-${Date.now().toString(36)}`
  S.partsDraft.push({ id, name: '新分区', tids: null, keywords: ['游戏', '鬼畜', '搞笑'] })
  S.activePartsDraft = [id]
  renderPartitions()
})

/** 设置页：快捷按钮编辑行 */
function addQuickRow(a?: QuickAction): void {
  const list = $('#quick-list')
  const row = document.createElement('div')
  row.className = 'source-row quick-row'
  const label = document.createElement('input')
  label.className = 'quick-label'
  label.placeholder = '按钮文字'
  label.value = a?.label ?? ''
  const prompt = document.createElement('input')
  prompt.className = 'quick-prompt'
  prompt.placeholder = '提示词 / 问题'
  prompt.value = a?.prompt ?? ''
  const mode = document.createElement('select')
  mode.className = 'quick-mode'
  const opts: [string, string][] = [
    ['send', '直接发送'],
    ['insert', '填入输入框'],
    ['image', '截图提问']
  ]
  for (const [v, t] of opts) {
    const o = document.createElement('option')
    o.value = v
    o.textContent = t
    mode.append(o)
  }
  mode.value = a?.mode ?? 'send'
  const del = document.createElement('button')
  del.type = 'button'
  del.className = 'btn small ghost'
  del.textContent = '删除'
  del.onclick = () => row.remove()
  row.append(label, prompt, mode, del)
  list.append(row)
}

function renderQuickSettings(): void {
  const list = $('#quick-list')
  list.innerHTML = ''
  for (const a of S.state?.settings.quickActions ?? []) addQuickRow(a)
}

function formLlm() {
  return {
    baseUrl: val('#set-baseurl'),
    model: val('#set-model'),
    modelVision: val('#set-model-vision'),
    modelFilter: val('#set-model-filter'),
    filterEnabled: input('#set-filter').checked
  }
}

function draftFromForm(): SourceConfig {
  const linkMustMatch = val('#src-linkmatch')
  return {
    id: S.draftId,
    kind: 'custom',
    name: val('#src-name'),
    enabled: true,
    entry: val('#src-entry'),
    selectors: {
      card: val('#src-card'),
      title: val('#src-title') || undefined,
      author: val('#src-author') || undefined,
      duration: val('#src-duration') || undefined,
      link: val('#src-link') || undefined
    },
    linkMustMatch: linkMustMatch || undefined
  }
}

function resetDraftForm(): void {
  S.draftId = `src-${Date.now().toString(36)}`
  for (const id of ['#src-name', '#src-entry', '#src-card', '#src-title', '#src-author', '#src-duration', '#src-link', '#src-linkmatch'])
    input(id).value = ''
  $('#src-status').textContent = ''
  $('#source-editor-summary').textContent = '+ 添加自定义检索源'
}

function renderSourcesList(): void {
  const box = $('#sources-list')
  box.innerHTML = ''
  for (const src of S.sources) {
    const row = document.createElement('div')
    row.className = 'source-row'
    const name = document.createElement('div')
    name.className = 'name'
    name.textContent = src.name
    const badge = document.createElement('span')
    badge.className = 'badge'
    badge.textContent = src.kind === 'builtin' ? '内置' : '自定义'
    const desc = document.createElement('div')
    desc.className = 'desc'
    desc.textContent = src.entry
    const toggle = document.createElement('label')
    toggle.className = 'row'
    const cb = document.createElement('input')
    cb.type = 'checkbox'
    cb.checked = src.enabled
    cb.onchange = () => {
      void invoke<SourceConfig[]>('sources:upsert', { ...src, enabled: cb.checked }).then((list) => {
        S.sources = list
        renderSourceChips()
      })
    }
    toggle.append(cb, document.createTextNode('启用'))
    row.append(name, badge, desc, toggle)
    if (src.kind === 'custom') {
      const edit = document.createElement('button')
      edit.className = 'btn small'
      edit.textContent = '编辑'
      edit.onclick = () => {
        S.draftId = src.id
        input('#src-name').value = src.name
        input('#src-entry').value = src.entry
        input('#src-card').value = src.selectors.card
        input('#src-title').value = src.selectors.title ?? ''
        input('#src-author').value = src.selectors.author ?? ''
        input('#src-duration').value = src.selectors.duration ?? ''
        input('#src-link').value = src.selectors.link ?? ''
        input('#src-linkmatch').value = src.linkMustMatch ?? ''
        $('#source-editor-summary').textContent = `编辑：${src.name}`
        const editor = $('#source-editor') as HTMLDetailsElement
        editor.open = true
        $('#src-status').textContent = ''
      }
      const del = document.createElement('button')
      del.className = 'btn small ghost'
      del.textContent = '删除'
      del.onclick = () =>
        confirmDialog('删除检索源', `确定删除「${src.name}」？`).then((ok) => {
          if (!ok) return
          void invoke<SourceConfig[]>('sources:remove', src.id).then((list) => {
            S.sources = list
            renderSourcesList()
            renderSourceChips()
          })
        })
      row.append(edit, del)
    }
    box.append(row)
  }
}

function renderAccounts(): void {
  const box = $('#accounts')
  box.innerHTML = ''
  for (const src of S.sources.filter((s) => s.loginUrl)) {
    const st = S.state?.accounts[src.id]
    const row = document.createElement('div')
    row.className = 'source-row'
    const name = document.createElement('div')
    name.className = 'name'
    name.textContent = src.name
    const badge = document.createElement('span')
    badge.className = 'badge ' + (st?.loggedIn ? 'ok' : 'warn')
    badge.textContent = accountLabel(src)
    const sp = document.createElement('div')
    sp.className = 'spacer'
    row.append(name, badge, sp)
    if (st?.loggedIn) {
      const out = document.createElement('button')
      out.className = 'btn small'
      out.textContent = '退出登录'
      out.onclick = () => void invoke('accounts:logout', src.id).then(() => loadState().then(renderAccounts))
      row.append(out)
    } else {
      const login = document.createElement('button')
      login.className = 'btn small primary'
      login.textContent = '登录'
      login.onclick = () => void invoke('accounts:login', src.id).then(() => loadState().then(renderAccounts))
      row.append(login)
    }
    box.append(row)
  }
}

window.ls.on('accounts:changed', () => void loadState().then(renderAccounts))

$('#btn-test-text').addEventListener('click', () =>
  invoke<{ ok: boolean; message: string }>('settings:test', 'text', { llm: formLlm(), apiKey: input('#set-key').value || undefined }).then((r) => {
    $('#test-result').textContent = (r.ok ? '✓ ' : '✗ ') + r.message
  })
)
$('#btn-test-vision').addEventListener('click', () =>
  invoke<{ ok: boolean; message: string }>('settings:test', 'vision', { llm: formLlm(), apiKey: input('#set-key').value || undefined }).then((r) => {
    $('#test-result').textContent = (r.ok ? '✓ 视觉可用：' : '✗ ') + r.message
  })
)

$('#btn-save-settings').addEventListener('click', async () => {
  const key = input('#set-key').value
  if (key) await invoke('settings:set-key', key)
  const budget = Number(input('#set-budget').value) || 30
  const quickActions: QuickAction[] = Array.from(document.querySelectorAll('#quick-list .quick-row')).map((row) => {
    const label = (row.querySelector('.quick-label') as HTMLInputElement).value.trim()
    const prompt = (row.querySelector('.quick-prompt') as HTMLInputElement).value.trim()
    const mode = (row.querySelector('.quick-mode') as HTMLSelectElement).value as QuickAction['mode']
    return { label, prompt, mode }
  }).filter((a) => a.label || a.prompt)
  await invoke('settings:update', {
    llm: formLlm(),
    budgetMinutes: budget,
    order: S.order,
    partitions: S.partsDraft,
    activePartitions: S.activePartsDraft,
    filterMode: S.filterModeDraft,
    updateFeed: input('#set-update-feed').value.trim(),
    quickActions
  })
  S.guard = await invoke<GuardState>('guard:state')
  input('#set-key').value = ''
  await loadState()
  fillSettingsForm()
  toast('已保存')
})

$('#quick-add').addEventListener('click', () => addQuickRow())

$('#btn-src-save').addEventListener('click', async () => {
  const status = $('#src-status')
  try {
    const draft = draftFromForm()
    S.sources = await invoke<SourceConfig[]>('sources:upsert', draft)
    status.textContent = `✓ 已保存「${draft.name}」`
    renderSourcesList()
    renderSourceChips()
    resetDraftForm()
  } catch (err) {
    status.textContent = `✗ ${(err as Error).message}`
  }
})

$('#btn-src-test').addEventListener('click', async () => {
  const status = $('#src-status')
  status.textContent = '正在检查…'
  try {
    const r = await invoke<{ count: number; challenge: boolean; items: { title: string }[]; error?: string }>(
      'sources:test',
      draftFromForm(),
      val('#src-testq')
    )
    if (r.count) status.textContent = `✓ 抽到 ${r.count} 条：${r.items.map((i) => i.title).join(' / ')}`
    else if (r.challenge) status.textContent = '⚠ 该站点要求人机验证，需先在浏览器里通过一次'
    else status.textContent = '✗ 没有抽到结果，试试「点选卡片推断选择器」'
  } catch (err) {
    status.textContent = `✗ ${(err as Error).message}`
  }
})

$('#btn-src-pick').addEventListener('click', async () => {
  const status = $('#src-status')
  if (!val('#src-entry')) {
    status.textContent = '✗ 请先填写搜索地址'
    return
  }
  if (!S.draftId) S.draftId = `src-${Date.now().toString(36)}`
  status.textContent = '请在页面中点选一张结果卡片…'
  $('#view-message').textContent = '在下方页面中点击任意一个搜索结果卡片（Esc 取消）'
  $('#view-done').classList.add('hidden')
  showPage('view')
  pushBounds('#view-slot-2')
  try {
    const guess = await invoke<SelectorGuess | null>('sources:pick-start', draftFromForm(), val('#src-testq'))
    if (S.page !== 'view') return
    showPage('settings')
    if (guess) {
      if (guess.card) input('#src-card').value = guess.card
      if (guess.title) input('#src-title').value = guess.title
      if (guess.link) input('#src-link').value = guess.link
      if (guess.author) input('#src-author').value = guess.author
      if (guess.duration) input('#src-duration').value = guess.duration
      status.textContent = '✓ 已推断选择器，点「检查抽取」验证'
    } else status.textContent = '已取消'
  } catch (err) {
    showPage('settings')
    status.textContent = `✗ ${(err as Error).message}`
  }
})

// ---------- 启动 ----------

$('#recent-clear').addEventListener('click', async () => {
  await invoke('recent:clear')
  if (S.state) S.state.recent = []
  renderRecent([])
})
resetDraftForm()
showPage('search')
void loadState()
input('#search-input').focus()
