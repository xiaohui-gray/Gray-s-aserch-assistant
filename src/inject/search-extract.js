// 在搜索结果页执行：按选择器抽出结构化结果。由 main 以 ?raw 引入并注入。
(sel) => {
  const text = (el) =>
    el ? (el.getAttribute('title') || el.textContent || '').replace(/\s+/g, ' ').trim() : ''
  const out = []
  const seen = new Set()
  let cards = Array.from(document.querySelectorAll(sel.card))
  if (!cards.length) {
    // 兜底：以链接为准，向上找一个"像卡片"的容器
    const linkSel = sel.link || 'a[href]'
    cards = Array.from(document.querySelectorAll(linkSel))
      .map((a) => a.closest('[class*="card"], [class*="item"], li, article') || a.parentElement)
      .filter(Boolean)
  }
  for (const card of cards) {
    const links = Array.from(card.querySelectorAll(sel.link || 'a[href]'))
    const a = links.find((x) => (x.textContent || '').trim().length > 4) || links[0]
    const href = a ? a.href || a.getAttribute('href') || '' : ''
    if (!href || href.startsWith('javascript:') || seen.has(href)) continue
    seen.add(href)
    const titleEl = sel.title ? card.querySelector(sel.title) : a
    const img = card.querySelector('img')
    let cover = img ? img.getAttribute('src') || img.getAttribute('data-src') || img.src || '' : ''
    if (cover.startsWith('//')) cover = 'https:' + cover
    const stats = card.querySelectorAll('[class*="stats--item"]')
    const plays = stats.length ? (stats[0].textContent || '').replace(/\s+/g, ' ').trim() : ''
    const dateEl = sel.date ? card.querySelector(sel.date) : null
    const date = dateEl ? (dateEl.textContent || '').replace(/^[·\s]+/, '').trim() : ''
    out.push({
      url: href,
      title: text(titleEl) || text(a),
      author: sel.author ? text(card.querySelector(sel.author)) : '',
      duration: sel.duration ? text(card.querySelector(sel.duration)) : '',
      desc: sel.desc ? text(card.querySelector(sel.desc)).slice(0, 200) : '',
      cover,
      plays,
      date
    })
  }
  return out
}
