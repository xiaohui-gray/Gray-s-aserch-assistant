// 在播放页执行：只留播放器，持续清理，向壳汇报元信息与播放状态。
(cfg) => {
  if (window.__lsPlayerInstalled) {
    window.__lsApply && window.__lsApply(cfg.hide)
    return
  }
  window.__lsPlayerInstalled = true
  let overrides = []
  const style = document.createElement('style')
  style.id = 'ls-player-style'
  const cssOf = (sels) =>
    (sels || [])
      .filter(Boolean)
      .map((s) => s + '{display:none!important}')
      .join('\n')
  const apply = (hide) => {
    style.textContent = (cfg.css || '') + '\n' + cssOf([...(hide || []), ...overrides])
  }
  window.__lsApply = apply
  apply(cfg.hide)
  const install = () => (document.head || document.documentElement).appendChild(style)
  if (document.head) install()
  else document.addEventListener('DOMContentLoaded', install)

  window.addEventListener('message', (e) => {
    const d = e.data
    if (d && d.source === 'ls' && d.type === 'overrides') {
      overrides = Array.isArray(d.sels) ? d.sels : []
      apply(cfg.hide)
    }
  })

  // 平台会动态插回节点（登录浮层等），持续移除
  const removeNow = () => {
    for (const s of cfg.remove || []) {
      try {
        document.querySelectorAll(s).forEach((n) => n.remove())
      } catch (e) {}
    }
  }
  const start = () => {
    removeNow()
    try {
      new MutationObserver(removeNow).observe(document.documentElement, {
        childList: true,
        subtree: true
      })
    } catch (e) {}
  }
  if (document.body) start()
  else document.addEventListener('DOMContentLoaded', start)

  const report = (fn, payload) => {
    try {
      window.__ls && window.__ls[fn] && window.__ls[fn](payload)
    } catch (e) {}
  }
  // Esc 退出全屏（页面自身全屏或壳的全屏都走这里）
  document.addEventListener(
    'keydown',
    (e) => {
      if (e.key === 'Escape') {
        try {
          window.__ls && window.__ls.exitFullscreen && window.__ls.exitFullscreen()
        } catch (e2) {}
      }
    },
    true
  )
  let lastHref = ''
  const collectEplist = () => {
    try {
      const st = window.__INITIAL_STATE__ || {}
      const vd = st.videoData || {}
      const items = []
      let title = ''
      const curBv = (location.pathname.match(/BV[0-9A-Za-z]{10}/) || [])[0] || ''
      const pm = location.search.match(/[?&]p=(\d+)/)
      const curP = pm ? Number(pm[1]) : Number(st.p) || 1
      if (Array.isArray(st.availableVideoList) && st.availableVideoList.length) {
        title = (st.sectionsInfo && st.sectionsInfo.title) || (vd.ugc_season && vd.ugc_season.title) || '选集'
        for (const ep of st.availableVideoList) {
          const subs = Array.isArray(ep.list) && ep.list.length > 1 ? ep.list : null
          if (subs) {
            for (const s of subs) {
              items.push({
                title: (ep.title || s.title || '') + (s.title && s.title !== ep.title ? ' · ' + s.title : ''),
                url: 'https://www.bilibili.com/video/' + (s.bvid || ep.bvid) + '/?p=' + (s.p || 1)
              })
            }
          } else {
            items.push({ title: ep.title || '', url: 'https://www.bilibili.com/video/' + ep.bvid + '/' })
          }
        }
      } else if (Array.isArray(vd.pages) && vd.pages.length > 1) {
        title = vd.title || '分P'
        for (const pg of vd.pages) {
          items.push({
            title: 'P' + pg.page + ' ' + (pg.part || ''),
            url: 'https://www.bilibili.com/video/' + vd.bvid + '/?p=' + pg.page
          })
        }
      }
      for (const it of items) {
        const rest = it.url.split('/video/')[1] || ''
        const bv = rest.split('/')[0]
        const pMatch = it.url.match(/\?p=(\d+)/)
        it.current = bv === curBv && (pMatch ? Number(pMatch[1]) === curP : true)
      }
      report('reportEplist', { title, items: items.map(({ title, url, current }) => ({ title, url, current })) })
    } catch (e) {}
  }
  const sendMeta = () => {
    lastHref = location.href
    const st = window.__INITIAL_STATE__
    const v = st && st.videoData
    const m = location.pathname.match(/BV[0-9A-Za-z]{10}/)
    report('reportMeta', {
      id: m ? m[0] : location.href,
      url: location.href,
      title: v && v.title ? v.title : document.title,
      author: v && v.owner && v.owner.name ? v.owner.name : '',
      desc: v && v.desc ? String(v.desc).slice(0, 300) : ''
    })
    collectEplist()
  }
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', () => setTimeout(sendMeta, 800))
  } else {
    setTimeout(sendMeta, 400)
  }
  setInterval(() => {
    if (location.href !== lastHref) sendMeta()
    const v = document.querySelector('video')
    if (v) {
      report('reportState', {
        currentTime: v.currentTime || 0,
        duration: isFinite(v.duration) ? v.duration : 0,
        paused: !!v.paused
      })
    }
  }, 1000)
}
