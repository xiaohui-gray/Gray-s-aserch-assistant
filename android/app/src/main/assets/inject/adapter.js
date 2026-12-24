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
})()
