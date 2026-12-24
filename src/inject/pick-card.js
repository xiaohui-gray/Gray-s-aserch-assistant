// 自定义源"点选卡片"：用户点一张结果卡片，推断 card / title / link 等选择器。
() =>
  new Promise((resolve) => {
    document.getElementById('ls-pick-style')?.remove()
    const st = document.createElement('style')
    st.id = 'ls-pick-style'
    st.textContent =
      '.ls-pick-hover{outline:3px solid #60a5fa!important;outline-offset:-3px!important;background-color:rgba(96,165,250,.14)!important}'
    ;(document.head || document.documentElement).appendChild(st)
    const tip = document.createElement('div')
    tip.textContent = '点击任意一个搜索结果卡片 · Esc 取消'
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
      if (!el) return undefined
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
    const sig = (el) =>
      el.tagName +
      '.' +
      Array.from(el.classList || [])
        .filter((c) => !hashish(c))
        .join('.')
    // 向上找到"重复出现且含链接"的容器 → 那就是卡片
    const findCard = (el) => {
      let n = el
      for (let i = 0; i < 8 && n && n !== document.body; i++) {
        const p = n.parentElement
        if (p) {
          const same = Array.from(p.children).filter((x) => sig(x) === sig(n))
          if (same.length >= 3 && n.querySelector('a[href]')) return n
        }
        n = n.parentElement
      }
      return el.closest('a[href]') || el
    }
    const infer = (card) => {
      const links = Array.from(card.querySelectorAll('a[href]'))
      const linkEl = links.find((a) => (a.textContent || '').trim().length > 6) || links[0]
      const cands = Array.from(card.querySelectorAll('a, h1, h2, h3, h4, [class*="title"], [class*="name"]'))
      let titleEl = null
      let best = 0
      for (const c of cands) {
        const t = (c.textContent || '').trim()
        if (t.length > best && t.length < 200) {
          best = t.length
          titleEl = c
        }
      }
      const byClass = (re) =>
        Array.from(card.querySelectorAll('*')).find(
          (x) => typeof x.className === 'string' && re.test(x.className)
        )
      const au = byClass(/author|owner|up_|user|creator|channel/i)
      const du = byClass(/duration|length|time/i)
      return {
        card: selFor(card),
        title: titleEl ? selFor(titleEl) : undefined,
        link: linkEl ? selFor(linkEl) : undefined,
        author: au ? selFor(au) : undefined,
        duration: du ? selFor(du) : undefined
      }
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
      const target = cur
      cleanup()
      resolve(target ? infer(findCard(target)) : null)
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
    setTimeout(() => {
      if (document.getElementById('ls-pick-style')) {
        cleanup()
        resolve(null)
      }
    }, 180000)
  })
