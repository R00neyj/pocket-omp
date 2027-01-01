'use strict'
// Draws a formula or a diagram as a picture for the app (ui/Drawings.kt). The page is offline: the libraries are the
// only thing it can load, and what a conversation wrote reaches nothing but them.

window.MathJax = {
  startup: { typeset: false },
  options: { enableMenu: false, enableAssistiveMml: false },
  svg: { fontCache: 'none' },
  // Nothing may be fetched. Without the last two, what cannot be read is an error and not a red word.
  tex: { packages: { '[-]': ['autoload', 'require', 'noerrors', 'noundefined'] }, inlineMath: [], displayMath: [] },
}

const loading = {}
const load = name => loading[name] ??= new Promise((done, failed) => {
  const script = document.createElement('script')
  script.src = name + '.js'
  script.onload = done
  script.onerror = () => failed(new Error('Cannot load ' + name))
  document.head.append(script)
})

/** The formula as SVG, its size in px and how much of it hangs below the line. */
async function formula(source, display, ask) {
  await load('mathjax')
  await MathJax.startup.promise
  const svg = (await MathJax.tex2svgPromise(source, { display })).querySelector('svg')
  if (svg.querySelector('[data-mml-node="merror"]')) throw new Error('Not a formula')
  const [, top, width, height] = svg.getAttribute('viewBox').split(' ').map(Number)
  // A thousand units are one em.
  const px = units => units / 1000 * ask.em
  svg.style.color = ask.ink
  return { svg, width: px(width), height: px(height), below: px(height + top) }
}

async function diagram(source, ask) {
  await load('mermaid')
  mermaid.initialize({
    startOnLoad: false, securityLevel: 'strict', theme: ask.dark ? 'dark' : 'default', htmlLabels: false,
    flowchart: { htmlLabels: false }, fontFamily: 'sans-serif', maxTextSize: 50000,
  })
  const text = (await mermaid.render('d' + Date.now(), source)).svg
  const svg = new DOMParser().parseFromString(text, 'image/svg+xml').documentElement
  if (svg.nodeName !== 'svg') throw new Error('Not a diagram')
  const [, , width, height] = svg.getAttribute('viewBox').split(/[ ,]+/).map(Number)
  svg.style.maxWidth = ''
  return { svg, width, height, below: 0 }
}

/** ask: kind (inline, block or diagram), source, ink, dark, em, and for the picture scale and the most pixels. */
async function draw(id, ask) {
  try {
    const { svg, width, height, below } = ask.kind === 'diagram' ? await diagram(ask.source, ask) : await formula(ask.source, ask.kind === 'block', ask)
    if (!(width > 0 && height > 0)) throw new Error('Empty')
    const scale = Math.min(ask.scale, Math.sqrt(ask.pixels / (width * height)), 8000 / Math.max(width, height))
    svg.setAttribute('xmlns', 'http://www.w3.org/2000/svg')
    svg.setAttribute('width', width * scale)
    svg.setAttribute('height', height * scale)
    const image = new Image()
    image.src = 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(new XMLSerializer().serializeToString(svg))
    await image.decode()
    const canvas = document.createElement('canvas')
    canvas.width = Math.max(1, Math.ceil(width * scale))
    canvas.height = Math.max(1, Math.ceil(height * scale))
    canvas.getContext('2d').drawImage(image, 0, 0, canvas.width, canvas.height)
    app.drawn(id, width, height, below, canvas.toDataURL('image/png').split(',')[1])
  } catch (e) {
    app.failed(id, String(e && e.message || e).slice(0, 300))
  }
}
