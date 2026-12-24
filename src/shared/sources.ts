import type { SourceConfig } from './types'

/**
 * 内置源：B站。这份配置就是"平台适配层"的全部——自定义源只需填 entry + selectors。
 * 选择器按 2025 年网页版结构编写，标注为待核实项：若失效，用"隐藏此元素 / 点选卡片"修复后更新这里。
 */
export const BILIBILI: SourceConfig = {
  id: 'bilibili',
  kind: 'builtin',
  name: 'B站',
  enabled: true,
  entry: 'https://search.bilibili.com/all?keyword={q}{tids}{order}',
  selectors: {
    card: '.bili-video-card',
    title: '.bili-video-card__info--tit',
    author: '.bili-video-card__info--author',
    duration: '.bili-video-card__stats__duration, .bili-video-card__stats--duration',
    link: "a[href*='/video/BV']",
    desc: '.bili-video-card__info--desc',
    date: '.bili-video-card__info--date'
  },
  linkMustMatch: '^https://www\\.bilibili\\.com/video/BV[0-9A-Za-z]{10}',
  allowedUrls: ['^https://www\\.bilibili\\.com/video/BV[0-9A-Za-z]{10}'],
  partition: 'persist:bilibili',
  blockedRequests: [
    'api\\.bilibili\\.com/x/web-interface/popular',
    'api\\.bilibili\\.com/x/web-interface/ranking',
    'api\\.bilibili\\.com/x/web-interface/dynamic',
    'api\\.bilibili\\.com/x/web-interface/wbi/index/top/feed',
    'api\\.bilibili\\.com/x/web-interface/archive/related',
    'api\\.bilibili\\.com/x/web-interface/search/square',
    'api\\.bilibili\\.com/x/v2/dm',
    'comment\\.bilibili\\.com/',
    'api\\.bilibili\\.com/x/ad/',
    'api\\.live\\.bilibili\\.com/'
  ],
  challengePatterns: ['^https://passport\\.bilibili\\.com/h5-app', '^https://www\\.bilibili\\.com/blackboard/'],
  playerHide: [
    '#biliMainHeader',
    '#internationalHeader',
    '.bili-header__bar',
    '.right-container',
    '#reco_list',
    '#comment',
    '.video-desc-container',
    '#v_desc',
    '.up-info-container',
    '#v_upname',
    '.membersinfo-wrapper',
    '.video-tag-container',
    '.tag-panel',
    '.video-action-area',
    '.video-page-special-card',
    '.video-page-game-card',
    '.video-page-operator-card',
    '.video-pod',
    '.video-pod__list',
    '#slide_ad',
    '.video-ad',
    '.ad-report',
    '.pop-live-small-mode',
    '.bili-dyn-my-info',
    '.bili-dyn-mask',
    '.fixed-sidenav-storage',
    '.bili-video-page-anchor',
    '.bpx-player-ending',
    '.bpx-player-ending-related',
    '.bpx-player-ending-panel',
    '.bpx-player-dm-wrap',
    '.bpx-player-sendbar',
    '.bpx-player-sending-area',
    '.bpx-player-video-info',
    '.bpx-player-toast-wrap',
    '.bpx-player-new-dialogue-area',
    '.bpx-player-render-dm-wrap',
    '.bpx-player-summary-wrap',
    '.bpx-player-miniscreen',
    '.next-button',
    '.bpx-player-ctrl-eplist',
    '.resizable-component.note-pc',
    '.video-note-sidebar-panel',
    '.video-note',
    '.note-container',
    'footer'
  ],
  playerRemove: ['.bili-mini-mask', '.login-scan-modal', '.bili-mini-login-wrapper', '.bili-mini-close-icon'],
  playerCss: `
html,body{overflow:hidden!important;background:#000!important;min-width:0!important}
body{visibility:hidden!important}
#bilibili-player,#bilibili-player *{visibility:visible!important}
#bilibili-player{position:fixed!important;left:0!important;top:max(0px, calc((100vh - 56.25vw) / 2))!important;width:100vw!important;height:min(100vh, 56.25vw)!important;max-width:none!important;z-index:2147483000!important;background:#000!important}
#bilibili-player .bpx-player-control-wrap,#bilibili-player .bpx-player-control-bottom{opacity:1!important}
#bilibili-player .bpx-player-control-bottom-center,#bilibili-player .bpx-player-control-bottom-center *{visibility:hidden!important;pointer-events:none!important}
#bilibili-player .bpx-player-pbp{visibility:hidden!important;pointer-events:none!important}
#bilibili-player .bpx-player-ending-wrap,#bilibili-player .bpx-player-ending-wrap *{pointer-events:none!important}
#bilibili-player .bpx-player-ctrl-eplist-menu-wrap,#bilibili-player .bpx-player-ctrl-eplist-episodes-content{background:rgba(15,17,21,.97)!important;border-radius:10px!important;box-shadow:0 10px 30px rgba(0,0,0,.5)!important}
.player-wrap,.player-wrapper{position:static!important;width:100%!important;height:100%!important;max-width:none!important;margin:0!important}
.bpx-docker.bpx-docker-major{position:static!important;width:100%!important;height:100%!important}
.bpx-player-container,.bpx-player-primary-area{width:100%!important;height:100%!important;max-width:none!important}
.left-container,.video-container,.video-container-v1,#app{width:100%!important;max-width:none!important;margin:0!important;padding:0!important}
`,
  loginCookie: 'SESSDATA',
  loginUrl: 'https://passport.bilibili.com/login',
  authUrls: ['^https://([a-z0-9-]+\\.)?bilibili\\.com/'],
  navUrl: 'https://api.bilibili.com/x/web-interface/nav',
  tidsOptions: { 不限: null, 知识区: 36, 科技区: 188 }
}

export const BUILTIN_SOURCES: SourceConfig[] = [BILIBILI]

/** 由 entry 推导出"允许导航的域名"正则，作为自定义源的默认白名单 */
export function hostPatternOf(entryUrl: string): string {
  try {
    const host = new URL(entryUrl).host
    return `^https?://([a-z0-9-]+\\.)*${host.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}/`
  } catch {
    return '^https?://'
  }
}

export function buildEntryUrl(
  src: SourceConfig,
  q: string,
  tids: number | null | undefined,
  order?: string
): string {
  const tidsSeg = tids == null ? '' : `&tids=${tids}`
  const orderSeg = !order || order === 'totalrank' ? '' : `&order=${encodeURIComponent(order)}`
  return src.entry
    .replace(/\{q\}/g, encodeURIComponent(q))
    .replace(/\{tids\}/g, tidsSeg)
    .replace(/\{order\}/g, orderSeg)
}
