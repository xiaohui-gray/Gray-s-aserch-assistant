// "隐藏此元素"：悬停高亮，点击确认，Esc 取消。返回生成的选择器（或 null）。
() =>
  new Promise((resolve) => {
    document.getElementById('ls-picker-style')?.remove()
    const st = document.createElement('style')
    st.id = 'ls-picker-style'
    st.textContent =
      '.ls-pick-hover{outline:3px solid #4ade80!important;outline-offset:-3px!important;background-color:rgba(74,222,128,.14)!important}'
    ;(document.head || document.documentElement).appendChild(st)
    const tip = document.createElement('div')
    tip.textContent = '移动鼠标选择要隐藏的元素 · 点击确认 · Esc 取消'
    tip.style.cssText =
      'position:fixed;top:8px;left:50%;transform:translateX(-50%);z-index:2147483647;background:#111;color:#fff;padding:6px 12px;border-radius:6px;font:13px sans-serif;pointer-events:none'
    document.body.appendChild(tip)

    let cur = null
    const setCur = (el) => {
      if (cur === el) return
      if (cur) cur.classList.remove('ls-pick-hover')
      cur = el
      if (cur && cur.classList) cur.classList.add('ls-pick-hover')
    }
    const over = (e) => {
      e.preventDefault()
      e.stopPropagation()
      setCur(document.elementFromPoint(e.clientX, e.clientY))
    }
    const hashish = (c) => c.length > 24 || /^[a-z0-9_-]{10,}$/i.test(c) || /\d{4,}/.test(c)
    const selFor = (el) => {
      if (!el) return null
      if (el.id) return '#' + CSS.escape(el.id)
      for (const a of ['data-e2e', 'data-id', 'data-module', 'data-report', 'data-testid']) {
        if (el.hasAttribute && el.hasAttribute(a))
          return el.tagName.toLowerCase() + '[' + a + '="' + el.getAttribute(a) + '"]'
      }
      const classes = Array.from(el.classList || []).filter((c) => !hashish(c) && !c.startsWith('ls-'))
      if (classes.length) return el.tagName.toLowerCase() + '.' + classes.map((c) => CSS.escape(c)).join('.')
      const parts = []
      let n = el
      let depth = 0
      while (n && n !== document.body && depth < 6) {
        let s = n.tagName.toLowerCase()
        if (n.parentElement) {
          const sibs = Array.from(n.parentElement.children).filter((x) => x.tagName === n.tagName)
          if (sibs.length > 1) s += ':nth-of-type(' + (sibs.indexOf(n) + 1) + ')'
        }
        parts.unshift(s)
        n = n.parentElement
        depth++
      }
      return parts.join(' > ')
    }
    const cleanup = () => {
      document.removeEventListener('mousemove', over, true)
      document.removeEventListener('click', click, true)
      document.removeEventListener('keydown', key, true)
      if (cur && cur.classList) cur.classList.remove('ls-pick-hover')
      st.remove()
      tip.remove()
    }
    const click = (e) => {
      e.preventDefault()
      e.stopPropagation()
      const sel = cur ? selFor(cur) : null
      cleanup()
      resolve(sel)
    }
    const key = (e) => {
      if (e.key === 'Escape') {
        e.preventDefault()
        cleanup()
        resolve(null)
      }
    }
    document.addEventListener('mousemove', over, true)
    document.addEventListener('click', click, true)
    document.addEventListener('keydown', key, true)
    // 3 分钟无操作自动退出
    setTimeout(() => {
      if (document.getElementById('ls-picker-style')) {
        cleanup()
        resolve(null)
      }
    }, 180000)
  })
