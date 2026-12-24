import { app, BrowserWindow, Menu, shell } from 'electron'
import fs from 'node:fs'
import path from 'node:path'
import { Store } from './store'
import { SourceManager } from './sources'
import { Guard } from './guard'
import { LLMProvider, QnAService } from './llm'
import { registerIpc, type AppCtx } from './ipc'
import { BILIBILI } from '../shared/sources'

const isDev = !!process.env.ELECTRON_RENDERER_URL
const isSmoke = !!process.env.LS_SMOKE

// 从 Electron 宿主（如 DeepSeek Harness）的文件卡片启动时会继承此变量，electron.exe 会退化为纯 Node，不会出现窗口
if (process.env.ELECTRON_RUN_AS_NODE || typeof app === 'undefined') {
  console.error('[灰の搜索助手] 检测到 ELECTRON_RUN_AS_NODE=1：当前是以纯 Node 模式启动的，不会显示窗口。请在资源管理器里双击启动，或先清除该环境变量。')
  process.exit(1)
}

// 冒烟测试 / 便携模式：把用户数据目录指到指定位置
if (process.env.LS_USER_DATA) app.setPath('userData', process.env.LS_USER_DATA)

// 启动日志：无论以何种方式启动都在 <userData>/app.log 留痕，便于排查
const logPath = path.join(app.getPath('userData'), 'app.log')
const log = (...a: unknown[]): void => {
  const line = `[${new Date().toISOString()}] ${a.map((x) => (x instanceof Error ? x.stack ?? x.message : String(x))).join(' ')}\n`
  try {
    fs.mkdirSync(path.dirname(logPath), { recursive: true })
    fs.appendFileSync(logPath, line)
  } catch {
    /* 日志目录不可写时忽略 */
  }
  if (isSmoke || isDev) console.log(...a)
}
process.on('uncaughtException', (e) => log('uncaughtException', e))
process.on('unhandledRejection', (e) => log('unhandledRejection', e))
log('start', app.getVersion(), 'electron', process.versions.electron, 'userData', app.getPath('userData'))

if (!app.requestSingleInstanceLock()) {
  log('another instance is running, quitting')
  app.quit()
}

function createWindow(): BrowserWindow {
  const win = new BrowserWindow({
    width: 1280,
    height: 820,
    minWidth: 980,
    minHeight: 640,
    show: false,
    backgroundColor: '#0f1115',
    title: '灰の搜索助手',
    autoHideMenuBar: true,
    webPreferences: {
      preload: path.join(__dirname, '../preload/index.js'),
      sandbox: true,
      contextIsolation: true
    }
  })
  win.once('ready-to-show', () => {
    log('ready-to-show')
    if (!isSmoke) win.show()
  })
  // 保险：渲染层异常时 ready-to-show 可能不触发，3 秒后强制显示
  setTimeout(() => {
    if (!win.isDestroyed() && !win.isVisible() && !isSmoke) {
      log('ready-to-show not fired within 3s, showing window anyway')
      win.show()
    }
  }, 3000)
  // 壳窗口自己永不导航；外链交给系统浏览器
  win.webContents.setWindowOpenHandler(({ url }) => {
    if (/^https?:/i.test(url)) void shell.openExternal(url)
    return { action: 'deny' }
  })
  win.webContents.on('will-navigate', (e) => e.preventDefault())
  win.webContents.on('did-fail-load', (_e, code, desc, url) => log('did-fail-load', code, desc, url))
  win.webContents.on('render-process-gone', (_e, d) => log('render-process-gone', d.reason, d.exitCode))
  win.webContents.on('console-message', (d) => {
    if (d.level === 'warning' || d.level === 'error') log('renderer:', d.level, d.message)
  })
  if (isDev && process.env.ELECTRON_RENDERER_URL) void win.loadURL(process.env.ELECTRON_RENDERER_URL)
  else void win.loadFile(path.join(__dirname, '../renderer/index.html'))
  return win
}

app.whenReady().then(async () => {
  log('ready')
  Menu.setApplicationMenu(null)
  const store = new Store()
  const win = createWindow()
  if (process.env.LS_E2E_MAX) win.maximize()
  const qna = new QnAService()
  const guard = new Guard()
  const send = (channel: string, ...args: unknown[]): void => {
    if (!win.isDestroyed()) win.webContents.send(channel, ...args)
  }
  const sources = new SourceManager(
    win,
    path.join(__dirname, '../preload/platform.js'),
    (ev) => send('view:event', ev),
    (id) => store.data.overrides[id] ?? []
  )
  const ctx: AppCtx = {
    win,
    store,
    sources,
    qna,
    guard,
    intent: null,
    meta: null,
    playerState: null,
    currentSource: null,
    llm: () => new LLMProvider(store.data.settings.llm, store.getApiKey()),
    send
  }
  registerIpc(ctx)
  if (isSmoke) await smoke(ctx)
  if (process.env.LS_E2E) void e2e(ctx)
})

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit()
})

/** 冒烟：真实跑一次 B站搜索抓取，打印结果数与前几条，然后退出 */
async function smoke(ctx: AppCtx): Promise<void> {
  log('smoke start')
  const src = ctx.store.source('bilibili') ?? BILIBILI
  const timer = setTimeout(() => {
    log('smoke timeout, quitting')
    app.quit()
  }, 45_000)
  try {
    const r = await ctx.sources.search(src, '高等数学 极限', 36)
    log(`smoke items=${r.items.length} challenge=${r.challenge} error=${r.error ?? '-'}`)
    log('smoke page url:', ctx.sources.currentUrl('bilibili'))
    for (const it of r.items.slice(0, 3)) log(' -', it.title, '|', it.author, '|', it.duration, '|', it.url)
  } catch (err) {
    log('smoke search failed:', err)
  }
  clearTimeout(timer)
  log('smoke done')
  app.quit()
}

/** E2E（调试）：自动搜索 → 点开第一条 → 读播放器控制条状态并截图，然后退出。不参与发布流程 */
const sleepMs = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms))
async function e2e(ctx: AppCtx): Promise<void> {
  const out: string[] = []
  const ud = app.getPath('userData')
  try {
    await sleepMs(2500)
    const wc = ctx.win.webContents
    await wc.executeJavaScript(
      `(() => { const i = document.getElementById('search-input'); i.value = '高等数学 极限'; document.getElementById('search-form').requestSubmit(); return true })()`
    )
    await sleepMs(7000)
    const clicked = await wc.executeJavaScript(
      `(() => { const c = [...document.querySelectorAll('.card-item')].find(x => !x.classList.contains('folded')); if (!c) return false; c.click(); return true })()`
    )
    out.push('clicked=' + String(clicked))
    // 观察打开后 12 秒内的状态变化：是否进全屏、视图 bounds 是否变化、控制条是否被隐藏
    const vwc0 = ctx.sources.activeWebContents()
    for (let i = 0; i < 14; i++) {
      await sleepMs(700)
      if (!vwc0) break
      const st = await vwc0
        .executeJavaScript(`(() => {
          const w = document.querySelector('.bpx-player-control-wrap');
          const p = document.querySelector('#bilibili-player');
          const r = p ? p.getBoundingClientRect() : null;
          return JSON.stringify({ fs: !!document.fullscreenElement, fsEl: document.fullscreenElement ? (document.fullscreenElement.id || document.fullscreenElement.className || document.fullscreenElement.tagName) : '', inner: innerWidth + 'x' + innerHeight, wrapDis: w ? getComputedStyle(w).display : 'none', wrapH: w ? Math.round(w.getBoundingClientRect().height) : 0, player: r ? Math.round(r.top) + '-' + Math.round(r.bottom) : 'none' })
        })()`)
        .catch((e) => 'ERR ' + (e as Error).message)
      out.push('t+' + (i + 1) * 0.7 + 's fullscreen=' + ctx.win.isFullScreen() + ' view=' + ctx.sources.debugInfo() + ' page=' + st)
    }
    const epUi = await ctx.win.webContents.executeJavaScript(`(() => { const m = document.getElementById('eplist-module'); const b = document.getElementById('eplist-body'); const c = document.getElementById('eplist-count'); return JSON.stringify({ cls: m ? m.className : 'none', count: c ? c.textContent : '', items: b ? b.querySelectorAll('.eplist-item').length : -1 }) })()`).catch((e) => 'ERR ' + e.message)
    out.push('eplist module: ' + epUi)
    await sleepMs(1000)
    out.push('debug: ' + ctx.sources.debugInfo())
    // 模拟用户点击 / 双击视频（B站双击 = 切 HTML5 全屏）
    if (vwc0) {
      const c = await vwc0.executeJavaScript(`(() => { const r = document.querySelector('#bilibili-player').getBoundingClientRect(); return JSON.stringify({ cx: Math.round(r.left + r.width / 2), cy: Math.round(r.top + r.height / 2) }) })()`).catch(() => null)
      if (c) {
        const p = JSON.parse(c) as { cx: number; cy: number }
        vwc0.sendInputEvent({ type: 'mouseMove', x: p.cx, y: p.cy })
        await sleepMs(200)
        vwc0.sendInputEvent({ type: 'mouseDown', x: p.cx, y: p.cy, button: 'left', clickCount: 2 })
        vwc0.sendInputEvent({ type: 'mouseUp', x: p.cx, y: p.cy, button: 'left', clickCount: 2 })
        await sleepMs(1500)
        out.push('after dblclick: winFullscreen=' + ctx.win.isFullScreen() + ' view=' + ctx.sources.debugInfo())
        const s2 = await vwc0.executeJavaScript(`(() => JSON.stringify({ fs: !!document.fullscreenElement, videos: document.querySelectorAll('video').length, players: document.querySelectorAll('#bilibili-player, .bpx-player-container').length, wrapDis: (() => { const w = document.querySelector('.bpx-player-control-wrap'); return w ? getComputedStyle(w).display : 'none' })() }))()`).catch((e) => 'ERR ' + e.message)
        out.push('page after dblclick: ' + s2)
      }
    }
    const vwc = ctx.sources.activeWebContents()
    if (!vwc) out.push('no active view')
    else {
      const info = await vwc.executeJavaScript(`(() => {
        const q = (sel) => { const e = document.querySelector(sel); if (!e) return sel + ': MISSING'; const r = e.getBoundingClientRect(); const cs = getComputedStyle(e); return sel + ' top=' + Math.round(r.top) + ' bottom=' + Math.round(r.bottom) + ' h=' + Math.round(r.height) + ' dis=' + cs.display + ' op=' + cs.opacity + ' pos=' + cs.position };
        return JSON.stringify({ innerW: innerWidth, innerH: innerHeight, player: q('#bilibili-player'), wrap: q('.bpx-player-control-wrap'), bottom: q('.bpx-player-control-bottom'), progress: q('.bpx-player-progress-wrap'), speed: q('.bpx-player-ctrl-playbackrate'), paused: (document.querySelector('video') || {}).paused, cls: String((document.querySelector('.bpx-player-container') || {}).className) })
      })()`)
      out.push('view: ' + info)
      const img = await vwc.capturePage()
      fs.writeFileSync(path.join(ud, 'e2e-view.png'), img.toPNG())
      out.push('screenshot saved: ' + path.join(ud, 'e2e-view.png'))
      // 真实鼠标移入视频区域，确认控制条是否出现
      for (let i = 0; i < 8; i++) {
        vwc.sendInputEvent({ type: 'mouseMove', x: 200 + i * 30, y: 300 + i * 5 })
        await sleepMs(80)
      }
      await sleepMs(900)
      const info2 = await vwc.executeJavaScript(`(() => {
        const q = (sel) => { const e = document.querySelector(sel); if (!e) return sel + ': MISSING'; const r = e.getBoundingClientRect(); const cs = getComputedStyle(e); return sel + ' top=' + Math.round(r.top) + ' bottom=' + Math.round(r.bottom) + ' op=' + cs.opacity + ' dis=' + cs.display };
        return JSON.stringify({ cls: String((document.querySelector('.bpx-player-container') || {}).className), bottom: q('.bpx-player-control-bottom'), progress: q('.bpx-player-progress-wrap'), speed: q('.bpx-player-ctrl-playbackrate'), quality: q('.bpx-player-ctrl-quality'), full: q('.bpx-player-ctrl-full') })
      })()`)
      out.push('after hover: ' + info2)
      const img2 = await vwc.capturePage()
      fs.writeFileSync(path.join(ud, 'e2e-view-hover.png'), img2.toPNG())
      out.push('hover screenshot: ' + path.join(ud, 'e2e-view-hover.png'))
    }
  } catch (e) {
    out.push('ERR ' + ((e as Error).stack ?? (e as Error).message))
  }
  fs.writeFileSync(path.join(ud, 'e2e.txt'), out.join('\n'))
  log('[e2e]', out.join(' | '))
  app.quit()
}
