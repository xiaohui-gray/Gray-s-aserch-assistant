// 手机版播放页（m.bilibili.com/video/...）净化 + 状态上报。
// CSS 由 Kotlin 侧通过 window.__lsMobileCss 提供（document-start 样式表 + 这里兜底）。
(function () {
  if (window.__lsMobileInstalled) return
  window.__lsMobileInstalled = true

  var css = window.__lsMobileCss || ''
  var overrides = []
  var style = document.createElement('style')
  style.id = 'ls-mobile-style'
  var apply = function () {
    style.textContent =
      css +
      '\n' +
      overrides
        .filter(Boolean)
        .map(function (s) { return s + '{display:none!important}' })
        .join('\n')
  }
  apply()
  window.__lsApply = function (sels) {
    overrides = Array.isArray(sels) ? sels : []
    apply()
  }
  var install = function () { (document.head || document.documentElement).appendChild(style) }
  if (document.head) install()
  else document.addEventListener('DOMContentLoaded', install)

  // ---- 文本启发式清理："打开 App / 下载 App" 等浮层（CSS 可能漏掉的）----
  var BAD = /打开(哔哩哔哩)?\s*App|打开客户端|打开app|下载(哔哩哔哩)?\s*App|App内(观看|打开|畅享|体验)|立即打开|用App看|极速版/i
  var cleanup = function () {
    try {
      if (!document.body) return
      var els = document.body.querySelectorAll('div,section,aside,nav,a,button,span,p,img,svg')
      var n = Math.min(els.length, 4000)
      for (var i = 0; i < n; i++) {
        var el = els[i]
        if (el.__lsHidden) continue
        var cn = typeof el.className === 'string' ? el.className : ''
        if (/player|video|bpx|ctrl|control|media/i.test(cn)) continue
        var t = (el.textContent || '').trim()
        if (t && t.length < 40 && BAD.test(t) && !el.querySelector('video')) {
          el.__lsHidden = true
          el.style.setProperty('display', 'none', 'important')
        }
      }
    } catch (e) {}
  }
  var timer = null
  var schedule = function () {
    if (timer) return
    timer = setTimeout(function () { timer = null; cleanup() }, 300)
  }
  var start = function () {
    cleanup()
    try {
      new MutationObserver(schedule).observe(document.documentElement, { childList: true, subtree: true })
    } catch (e) {}
  }
  if (document.body) start()
  else document.addEventListener('DOMContentLoaded', start)

  // 安卓 WebView 的自动播放策略：首次触摸时尝试播放
  var once = function () {
    var v = document.querySelector('video')
    if (v && v.paused) v.play().catch(function () {})
    document.removeEventListener('touchstart', once)
  }
  document.addEventListener('touchstart', once, { passive: true })

  var report = function (fn, payload) {
    try { window.__ls && window.__ls[fn] && window.__ls[fn](payload) } catch (e) {}
  }

  document.addEventListener(
    'keydown',
    function (e) {
      if (e.key === 'Escape') {
        try { window.__ls && window.__ls.exitFullscreen && window.__ls.exitFullscreen() } catch (e2) {}
      }
    },
    true
  )

  var lastHref = ''
  var collectEplist = function () {
    try {
      var st = window.__INITIAL_STATE__ || {}
      var vd = st.videoData || {}
      var items = []
      var title = ''
      var curBv = (location.pathname.match(/BV[0-9A-Za-z]{10}/) || [])[0] || ''
      var pm = location.search.match(/[?&]p=(\d+)/)
      var curP = pm ? Number(pm[1]) : Number(st.p) || 1
      if (Array.isArray(st.availableVideoList) && st.availableVideoList.length) {
        title = (st.sectionsInfo && st.sectionsInfo.title) || (vd.ugc_season && vd.ugc_season.title) || '选集'
        for (var i = 0; i < st.availableVideoList.length; i++) {
          var ep = st.availableVideoList[i]
          items.push({ title: ep.title || '', url: 'https://www.bilibili.com/video/' + ep.bvid + '/' })
        }
      } else if (Array.isArray(vd.pages) && vd.pages.length > 1) {
        title = vd.title || '分P'
        for (var j = 0; j < vd.pages.length; j++) {
          var pg = vd.pages[j]
          items.push({ title: 'P' + pg.page + ' ' + (pg.part || ''), url: 'https://www.bilibili.com/video/' + vd.bvid + '/?p=' + pg.page })
        }
      }
      for (var k = 0; k < items.length; k++) {
        var it = items[k]
        var bv = (it.url.split('/video/')[1] || '').split('/')[0]
        var pMatch = it.url.match(/\?p=(\d+)/)
        it.current = bv === curBv && (pMatch ? Number(pMatch[1]) === curP : true)
      }
      report('reportEplist', { title: title, items: items })
    } catch (e) {}
  }
  var sendMeta = function () {
    lastHref = location.href
    var st = window.__INITIAL_STATE__
    var v = st && st.videoData
    var m = location.pathname.match(/BV[0-9A-Za-z]{10}/)
    var og = function (p) { var e = document.querySelector('meta[property="' + p + '"], meta[name="' + p + '"]'); return e ? e.getAttribute('content') || '' : '' }
    report('reportMeta', {
      id: m ? m[0] : location.href,
      url: location.href,
      title: (v && v.title) || og('og:title') || document.title || '',
      author: (v && v.owner && v.owner.name) || og('author') || '',
      desc: v && v.desc ? String(v.desc).slice(0, 300) : ''
    })
    collectEplist()
  }
  var whenReady = function () {
    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', function () { setTimeout(sendMeta, 800) })
    else setTimeout(sendMeta, 400)
  }
  whenReady()
  // 登录后自动切到可用的最高画质（面板里带 App 徽标的 1080P 需要 App，不发起点它）
  var qualityTried = false
  var tryBestQuality = function () {
    if (qualityTried) return
    var st = window.__INITIAL_STATE__ || {}
    var logged = !!(st.common && st.common.userInfo && st.common.userInfo.isLogin)
    if (!logged) { qualityTried = true; return }
    var btn = document.querySelector('.gsl-control-btn-quality')
    if (!btn) return
    var cur = (btn.innerText || '').trim()
    if (/1080P/.test(cur)) { qualityTried = true; return }
    qualityTried = true
    btn.click()
    setTimeout(function () {
      var items = Array.prototype.slice.call(document.querySelectorAll('.gsl-quality-item'))
      var best = items
        .filter(function (i) { return !i.querySelector('.gsl-quality-guide-badge') })
        .sort(function (a, b) { return Number(b.getAttribute('data-quality') || 0) - Number(a.getAttribute('data-quality') || 0) })[0]
      if (best) best.click()
    }, 600)
  }
  setInterval(tryBestQuality, 2000)
  setInterval(function () {
    if (location.href !== lastHref) whenReady()
    var v = document.querySelector('video')
    if (v) {
      report('reportState', {
        currentTime: v.currentTime || 0,
        duration: isFinite(v.duration) ? v.duration : 0,
        paused: !!v.paused,
        quality: ((document.querySelector('.gsl-control-btn-quality') || {}).innerText || '').trim().replace(/\s+/g, ' ').slice(0, 12),
        rate: v.playbackRate || 1
      })
      // 手机版页面默认是"打开App"态，播放器被收起；容器已由 CSS 强制展开，这里补一次自动播放
      if (v.paused && v.readyState >= 2 && !window.__lsAutoPlayTried) {
        window.__lsAutoPlayTried = true
        v.play().catch(function () { window.__lsAutoPlayTried = false })
      }
    }
  }, 1000)
})()
