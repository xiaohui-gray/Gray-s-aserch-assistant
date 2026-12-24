// 安卓适配层（document-start 注入）：把桌面 player.js 依赖的 window.__ls 桥到 @JavascriptInterface
(function () {
  if (window.__lsAndroidAdapter) return
  window.__lsAndroidAdapter = true
  var call = function (fn, payload) {
    try {
      var b = window.__lsAndroid
      if (b && b[fn]) b[fn](JSON.stringify(payload))
    } catch (e) {}
  }
  window.__ls = {
    reportState: function (p) { call('reportState', p) },
    reportMeta: function (p) { call('reportMeta', p) },
    reportEplist: function (p) { call('reportEplist', p) },
    hideElement: function (s) {
      try { var b = window.__lsAndroid; if (b && b.hideElement) b.hideElement(String(s)) } catch (e) {}
    },
    exitFullscreen: function () {
      try { var b = window.__lsAndroid; if (b && b.exitFullscreen) b.exitFullscreen() } catch (e) {}
    }
  }

  // WebView 里 100vh 可能是 0（桌面版/手机版页面都踩到过），统一用 JS 算播放器高度写进 CSS 变量
  var fit = function () {
    try {
      var vw = window.innerWidth || 0
      var vh = window.innerHeight || 0
      if (!vw || !vh) return
      var h = Math.min(vh, vw * 0.5625)
      var top = Math.max(0, (vh - h) / 2)
      var hpx = h + 'px'
      var tpx = top + 'px'
      // 值没变就不要反复写 CSS 变量（每次都写会触发样式重算 / 重绘）
      if (window.__lsFitH === hpx && window.__lsFitT === tpx) return
      var r = document.documentElement && document.documentElement.style
      if (!r) return
      window.__lsFitH = hpx
      window.__lsFitT = tpx
      r.setProperty('--ls-player-h', hpx)
      r.setProperty('--ls-player-top', tpx)
    } catch (e) {}
  }
  window.__lsFit = fit
  fit()
  window.addEventListener('resize', fit)
  document.addEventListener('DOMContentLoaded', fit)
  setInterval(fit, 1500)
})()
