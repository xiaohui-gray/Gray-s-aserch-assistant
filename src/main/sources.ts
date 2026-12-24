import { app, net, session, WebContentsView } from 'electron'
import type { BrowserWindow, Session } from 'electron'
import type { PageMode, SelectorGuess, SourceConfig, ViewEvent } from '../shared/types'
import { buildEntryUrl, hostPatternOf } from '../shared/sources'
import searchExtract from '../inject/search-extract.js?raw'
import playerScript from '../inject/player.js?raw'
import pickerScript from '../inject/picker.js?raw'
import pickCardScript from '../inject/pick-card.js?raw'

export interface ViewBounds {
  x: number
  y: number
  width: number
  height: number
}

export interface RawItem {
  url: string
  title: string
  author: string
  duration: string
  desc?: string
  cover?: string
  plays?: string
  date?: string
}

export interface SourceSearchOutcome {
  items: RawItem[]
  challenge: boolean
  error?: string
}

interface SourceView {
  src: SourceConfig
  view: WebContentsView
  ses: Session
  mode: PageMode
  blocked: RegExp[]
  challenges: RegExp[]
}

const sleep = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms))
const escapeRe = (s: string): string => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')

/** 去掉 UA 里的 Electron / 应用名标记，让自己看起来就是普通 Chrome（验证码更友好） */
function chromeUA(): string {
  let ua = app.userAgentFallback
  ua = ua.replace(/\s*Electron\/[\d.]+/i, '')
  ua = ua.replace(new RegExp(`\\s*${escapeRe(app.name)}/[\\d.]+`), '')
  return ua
}

/**
 * 受控浏览器内核：每个检索源一个 WebContentsView + 一个独立 session 分区。
 * 职责：URL 策略（search / player / browse）、请求拦截、脚本注入、隐藏抓取、净化播放、截图、点选。
 */
export class SourceManager {
  private views = new Map<string, SourceView>()
  private byWc = new Map<number, string>()
  private configured = new Set<string>()
  private bounds: ViewBounds = { x: 0, y: 0, width: 0, height: 0 }
  active: string | null = null
  private fullscreen = false
  private viewHidden = false

  constructor(
    private readonly win: BrowserWindow,
    private readonly preloadPath: string,
    private readonly emit: (ev: ViewEvent) => void,
    private readonly getOverrides: (sourceId: string) => string[]
  ) {
    // 窗口全屏 ↔ 视图铺满整个内容区；退出时恢复槽位尺寸
    win.on('enter-full-screen', () => {
      this.fullscreen = true
      this.applyBounds()
      this.emit({ type: 'fullscreen', source: this.active ?? '', on: true })
    })
    win.on('leave-full-screen', () => {
      this.fullscreen = false
      this.applyBounds()
      this.emit({ type: 'fullscreen', source: this.active ?? '', on: false })
    })
    win.on('resize', () => {
      if (this.fullscreen) this.applyBounds()
    })
  }

  /** 进入 / 退出全屏：页面自身的 HTML5 全屏按钮与壳的全屏按钮都走这里 */
  setWindowFullscreen(on: boolean): void {
    if (on) {
      this.win.setFullScreen(true)
      return
    }
    const sv = this.active ? this.views.get(this.active) : undefined
    if (sv && !sv.view.webContents.isDestroyed()) {
      sv.view.webContents
        .executeJavaScript('document.fullscreenElement && document.exitFullscreen ? document.exitFullscreen().catch(() => {}) : null')
        .catch(() => {})
    }
    this.win.setFullScreen(false)
  }

  isFullscreen(): boolean {
    return this.fullscreen || this.win.isFullScreen()
  }

  sourceOf(wcId: number): string | undefined {
    return this.byWc.get(wcId)
  }

  /** 当前可见视图的 webContents（E2E / 调试用） */
  activeWebContents(): Electron.WebContents | undefined {
    const sv = this.active ? this.views.get(this.active) : undefined
    return sv?.view.webContents
  }

  debugInfo(): string {
    const sv = this.active ? this.views.get(this.active) : undefined
    return JSON.stringify({
      active: this.active,
      slotBounds: this.bounds,
      viewBounds: sv ? sv.view.getBounds() : null,
      content: this.win.getContentSize(),
      winVisible: this.win.isVisible(),
      mode: sv?.mode
    })
  }

  sessionFor(src: SourceConfig): Session {
    const ses = session.fromPartition(src.partition ?? `persist:src-${src.id}`)
    if (!this.configured.has(src.id)) {
      this.configured.add(src.id)
      ses.setUserAgent(chromeUA())
      const initial = (src.blockedRequests ?? []).map((p) => new RegExp(p))
      if (initial.length) {
        ses.webRequest.onBeforeRequest({ urls: ['*://*/*'] }, (details, cb) => {
          const id = this.byWc.get(details.webContentsId ?? -1) ?? src.id
          const sv = this.views.get(id)
          const pats = sv ? sv.blocked : initial
          const skip = sv?.mode === 'browse'
          cb({ cancel: !skip && pats.some((r) => r.test(details.url)) })
        })
      }
    }
    return ses
  }

  /**
   * 按 B站 投稿分区（tids）过滤出候选 bvid 集合。
   * 网页搜索的 tids 参数已被 B站 下线（“分区筛选维护升级中”），改用搜索 API；
   * API 一次只接受一个 tids，多个分区时逐分区取并集。
   */
  async bvidSet(src: SourceConfig, keyword: string, tids: number, pages = 2): Promise<Set<string>> {
    const ses = this.sessionFor(src)
    const out = new Set<string>()
    for (let p = 1; p <= pages; p++) {
      const u =
        'https://api.bilibili.com/x/web-interface/search/type?search_type=video&keyword=' +
        encodeURIComponent(keyword) +
        `&tids=${tids}&page=${p}`
      try {
        const r = await ses.fetch(u, {
          headers: { Referer: 'https://search.bilibili.com/', 'User-Agent': chromeUA() }
        })
        if (!r.ok) continue
        const j = (await r.json()) as { data?: { result?: { bvid?: string }[] } }
        for (const it of j.data?.result ?? []) if (it.bvid) out.add(it.bvid)
      } catch {
        // 单页失败不影响其余页
      }
    }
    return out
  }

  ensure(src: SourceConfig): SourceView {
    const existing = this.views.get(src.id)
    if (existing) {
      existing.src = src
      existing.blocked = (src.blockedRequests ?? []).map((p) => new RegExp(p))
      existing.challenges = (src.challengePatterns ?? []).map((p) => new RegExp(p))
      return existing
    }
    const ses = this.sessionFor(src)
    const view = new WebContentsView({
      webPreferences: {
        preload: this.preloadPath,
        session: ses,
        sandbox: true,
        contextIsolation: true,
        backgroundThrottling: false,
        autoplayPolicy: 'no-user-gesture-required'
      }
    })
    const sv: SourceView = {
      src,
      view,
      ses,
      mode: 'search',
      blocked: (src.blockedRequests ?? []).map((p) => new RegExp(p)),
      challenges: (src.challengePatterns ?? []).map((p) => new RegExp(p))
    }
    this.views.set(src.id, sv)
    this.byWc.set(view.webContents.id, src.id)
    this.win.contentView.addChildView(view)
    this.setVisible(sv, false)

    const wc = view.webContents
    wc.setWindowOpenHandler(({ url }) => {
      if (this.allowed(sv, url)) wc.loadURL(url).catch(() => {})
      return { action: 'deny' }
    })
    wc.on('will-navigate', (details) => this.onNavigate(sv, details))
    wc.on('will-redirect', (details) => {
      if (!details.isMainFrame) return
      if (sv.mode !== 'browse' && !this.allowed(sv, details.url)) details.preventDefault()
    })
    wc.on('did-navigate', (_e, url: string) =>
      this.emit({ type: 'navigated', source: src.id, url, challenge: this.isChallenge(sv, url) })
    )
    wc.on('dom-ready', () => {
      if (sv.mode === 'player') this.injectPlayer(sv)
    })
    wc.on('did-navigate-in-page', () => {
      if (sv.mode === 'player') this.injectPlayer(sv)
    })
    wc.on('enter-html-full-screen', () => this.setWindowFullscreen(true))
    wc.on('leave-html-full-screen', () => this.setWindowFullscreen(false))
    return sv
  }

  // ---------- 策略 ----------

  private isChallenge(sv: SourceView, url: string): boolean {
    return sv.challenges.some((r) => r.test(url))
  }

  private isVideoLike(sv: SourceView, url: string): boolean {
    if (!sv.src.linkMustMatch) return false
    try {
      return new RegExp(sv.src.linkMustMatch).test(url)
    } catch {
      return false
    }
  }

  private allowed(sv: SourceView, url: string): boolean {
    if (sv.mode === 'browse' || this.isChallenge(sv, url)) return true
    const pats =
      sv.mode === 'player' && sv.src.allowedUrls?.length
        ? [...sv.src.allowedUrls]
        : [hostPatternOf(sv.src.entry)]
    if (sv.src.linkMustMatch) pats.push(sv.src.linkMustMatch)
    return pats.some((p) => {
      try {
        return new RegExp(p).test(url)
      } catch {
        return false
      }
    })
  }

  private onNavigate(sv: SourceView, details: { url: string; preventDefault(): void }): void {
    if (sv.mode === 'browse' || this.isChallenge(sv, details.url)) return
    if (this.isVideoLike(sv, details.url)) {
      // 播放模式下直接放行：选集 / 分P / 合集切换（可能是不同 BV）交给 B站 页面自己处理
      if (sv.mode === 'player') return
      details.preventDefault()
      this.emit({ type: 'open-video', source: sv.src.id, url: details.url })
      return
    }
    if (!this.allowed(sv, details.url)) {
      details.preventDefault()
      this.emit({ type: 'blocked', source: sv.src.id, url: details.url })
    }
  }

  // ---------- 可见性与位置 ----------

  private setVisible(sv: SourceView, v: boolean): void {
    if (typeof sv.view.setVisible === 'function') sv.view.setVisible(v)
    else if (!v) sv.view.setBounds({ x: 0, y: 0, width: 0, height: 0 })
  }

  /** 临时显示 / 隐藏当前视图（弹窗展示时用，不改变 active、不暂停） */
  setVisibleForActive(on: boolean): void {
    const sv = this.active ? this.views.get(this.active) : undefined
    if (!sv) return
    this.viewHidden = !on
    if (on) this.applyBounds()
    else this.setVisible(sv, false)
  }

  setBounds(b: ViewBounds): void {
    this.bounds = b
    if (!this.fullscreen) this.applyBounds()
  }

  private applyBounds(): void {
    const sv = this.active ? this.views.get(this.active) : undefined
    if (!sv) return
    let b: ViewBounds
    if (this.fullscreen) {
      const [w, h] = this.win.getContentSize()
      b = { x: 0, y: 0, width: w, height: h }
    } else {
      b = this.bounds.width > 10 && this.bounds.height > 10 ? this.bounds : { x: 0, y: 0, width: 900, height: 600 }
    }
    if (this.viewHidden) {
      this.setVisible(sv, false)
      return
    }
    sv.view.setBounds(b)
    this.setVisible(sv, true)
  }

  hideActive(): void {
    const sv = this.active ? this.views.get(this.active) : undefined
    if (sv) {
      // 离开播放页时暂停视频，避免返回结果页后音频继续播放
      if (!sv.view.webContents.isDestroyed()) {
        void sv.view.webContents
          .executeJavaScript('document.querySelectorAll("video").forEach((v) => { try { v.pause() } catch (e) {} })')
          .catch(() => {})
      }
      this.setVisible(sv, false)
    }
    this.active = null
    this.viewHidden = false
    if (this.win.isFullScreen()) this.win.setFullScreen(false)
  }

  showActive(sourceId: string): void {
    this.active = sourceId
    this.viewHidden = false
    this.applyBounds()
  }

  currentUrl(sourceId: string): string {
    const sv = this.views.get(sourceId)
    return sv ? sv.view.webContents.getURL() : ''
  }

  // ---------- 搜索（隐藏抓取） ----------

  async search(
    src: SourceConfig,
    q: string,
    tids: number | null | undefined,
    order?: string
  ): Promise<SourceSearchOutcome> {
    const sv = this.ensure(src)
    sv.mode = 'search'
    this.hideActive()
    this.setVisible(sv, false)
    const wc = sv.view.webContents
    try {
      await wc.loadURL(buildEntryUrl(src, q, tids, order))
    } catch {
      /* 重定向被拦或 ERR_ABORTED：继续检查页面状态 */
    }
    const ok = await this.waitForCards(wc, src.selectors.card, 12_000)
    const cur = wc.getURL()
    if (!ok) {
      const challenge = this.isChallenge(sv, cur) || /passport\.|geetest|captcha|verify/i.test(cur)
      return { items: [], challenge, error: 'no-results' }
    }
    const raw = (await wc.executeJavaScript(`(${searchExtract})(${JSON.stringify(src.selectors)})`)) as RawItem[]
    return { items: Array.isArray(raw) ? raw : [], challenge: false }
  }

  private async waitForCards(wc: Electron.WebContents, selector: string, timeout: number): Promise<boolean> {
    const end = Date.now() + timeout
    while (Date.now() < end) {
      try {
        const n = (await wc.executeJavaScript(`document.querySelectorAll(${JSON.stringify(selector)}).length`)) as number
        if (n > 0) return true
      } catch {
        /* 页面尚未就绪 */
      }
      await sleep(400)
    }
    return false
  }

  // ---------- 播放（净化） ----------

  async openPlayer(src: SourceConfig, url: string, overrides: string[]): Promise<void> {
    const sv = this.ensure(src)
    sv.mode = 'player'
    this.active = src.id
    this.applyBounds()
    wcSend(sv, 'ls:overrides', overrides)
    try {
      await sv.view.webContents.loadURL(url)
    } catch {
      /* 忽略 */
    }
  }

  async reloadActive(): Promise<void> {
    const sv = this.active ? this.views.get(this.active) : undefined
    if (!sv) return
    wcSend(sv, 'ls:overrides', this.getOverrides(sv.src.id))
    sv.view.webContents.reload()
  }

  private injectPlayer(sv: SourceView): void {
    const overrides = this.getOverrides(sv.src.id)
    const cfg = {
      css: sv.src.playerCss ?? '',
      hide: [...(sv.src.playerHide ?? []), ...overrides],
      remove: sv.src.playerRemove ?? []
    }
    sv.view.webContents.executeJavaScript(`(${playerScript})(${JSON.stringify(cfg)})`).catch(() => {})
  }

  sendOverrides(sourceId: string, list: string[]): void {
    const sv = this.views.get(sourceId)
    if (sv) wcSend(sv, 'ls:overrides', list)
  }

  // ---------- 截图 / 点选 ----------

  /** 截当前可见视图，按服务端上限（≈1300×1300 像素）缩放，返回 JPEG data URL */
  async capture(): Promise<string | null> {
    const sv = this.active ? this.views.get(this.active) : undefined
    if (!sv) return null
    let img = await sv.view.webContents.capturePage()
    const { width, height } = img.getSize()
    const px = width * height
    const target = 1_690_000
    if (px > target) img = img.resize({ width: Math.round(width * Math.sqrt(target / px)) })
    return 'data:image/jpeg;base64,' + img.toJPEG(85).toString('base64')
  }

  async runPicker(): Promise<string | null> {
    const sv = this.active ? this.views.get(this.active) : undefined
    if (!sv) return null
    const sel = (await sv.view.webContents.executeJavaScript(`(${pickerScript})()`)) as string | null
    return sel ?? null
  }

  /** 自定义源：以 browse 模式打开搜索页，等用户点一张卡片，推断选择器 */
  async pickCard(src: SourceConfig, q: string): Promise<SelectorGuess | null> {
    const sv = this.ensure(src)
    sv.mode = 'browse'
    this.active = src.id
    this.applyBounds()
    try {
      await sv.view.webContents.loadURL(buildEntryUrl(src, q, null))
    } catch {
      /* 忽略 */
    }
    await sleep(800)
    let guess: SelectorGuess | null = null
    try {
      guess = (await sv.view.webContents.executeJavaScript(`(${pickCardScript})()`)) as SelectorGuess | null
    } finally {
      sv.mode = 'search'
      if (this.active === src.id) this.hideActive()
    }
    return guess ?? null
  }
}

function wcSend(sv: SourceView, channel: string, ...args: unknown[]): void {
  if (!sv.view.webContents.isDestroyed()) sv.view.webContents.send(channel, ...args)
}
