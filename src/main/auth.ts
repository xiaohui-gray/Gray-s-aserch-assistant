import { BrowserWindow } from 'electron'
import type { Session } from 'electron'
import type { AccountStatus, SourceConfig } from '../shared/types'

/** 按"会话 Cookie 是否存在"判断登录；能拿到昵称就拿（失败不影响判断） */
export async function accountStatus(ses: Session, src: SourceConfig): Promise<AccountStatus> {
  if (!src.loginCookie) return { loggedIn: true }
  let cookies: Electron.Cookie[] = []
  try {
    cookies = await ses.cookies.get({ name: src.loginCookie })
  } catch {
    return { loggedIn: false }
  }
  if (!cookies.length) return { loggedIn: false }
  if (!src.navUrl) return { loggedIn: true }
  try {
    const ctrl = new AbortController()
    const t = setTimeout(() => ctrl.abort(), 5000)
    const res = await ses.fetch(src.navUrl, { signal: ctrl.signal, credentials: 'include' })
    clearTimeout(t)
    const j = (await res.json()) as { code?: number; data?: { isLogin?: boolean; uname?: string } }
    return { loggedIn: !!j?.data?.isLogin, nickname: j?.data?.uname }
  } catch {
    return { loggedIn: true }
  }
}

/**
 * 登录窗口：auth 模式——只放行登录相关域名，用户自己完成扫码 / 验证码 / 滑块；
 * 轮询到会话 Cookie 出现即视为成功，自动关窗。程序不读取、不导出 Cookie 内容。
 */
export function openLoginWindow(parent: BrowserWindow, src: SourceConfig, ses: Session): Promise<AccountStatus> {
  return new Promise((resolve) => {
    const w = new BrowserWindow({
      width: 560,
      height: 780,
      parent,
      modal: true,
      title: `登录 ${src.name}`,
      autoHideMenuBar: true,
      webPreferences: { session: ses }
    })
    w.setMenu(null)
    const auth = (src.authUrls ?? []).map((p) => new RegExp(p))
    w.webContents.on('will-navigate', (d) => {
      if (!auth.some((r) => r.test(d.url))) d.preventDefault()
    })
    w.webContents.setWindowOpenHandler(({ url }) => {
      if (auth.some((r) => r.test(url))) void w.webContents.loadURL(url)
      return { action: 'deny' }
    })

    let done = false
    const finish = (st: AccountStatus): void => {
      if (done) return
      done = true
      clearInterval(timer)
      resolve(st)
      setTimeout(() => {
        if (!w.isDestroyed()) w.close()
      }, 900)
    }
    const timer = setInterval(() => {
      if (w.isDestroyed()) return finish({ loggedIn: false })
      void accountStatus(ses, src).then((st) => {
        if (st.loggedIn) finish(st)
      })
    }, 1200)
    w.on('closed', () => finish({ loggedIn: false }))
    void w.loadURL(src.loginUrl ?? 'about:blank')
  })
}
