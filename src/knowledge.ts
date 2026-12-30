import type { Report as DiagnosticReport } from './diagnostics'
import type { Incident } from './logs.ts'
import { mask } from './assistant.ts'

export const languages = {
  markdown: 'Markdown',
  sql: 'SQL',
  bash: 'Shell',
  java: 'Java',
  javascript: 'JavaScript',
  typescript: 'TypeScript',
  python: 'Python',
  json: 'JSON',
  yaml: 'YAML',
  xml: 'XML',
  plaintext: '纯文本',
}
export type Language = keyof typeof languages
export type Article = {
  id: string
  title: string
  language: Language
  body: string
  tags: string[]
  favorite: boolean
  updated: number
}
export function blankArticle(id: string, language: Language = 'markdown'): Article {
  return { id, title: '', language, body: '', tags: [], favorite: false, updated: Date.now() }
}
export function fromDiagnostic(report: DiagnosticReport): Article {
  const { entry, analysis, answer } = report
  const { guidance, previous, evidence } = analysis
  const job = entry.job + ' #' + entry.number
  return {
    ...blankArticle('diagnostic-' + entry.id),
    title: mask(entry.category + ' · ' + job).slice(0, 120),
    tags: ['Jenkins', '故障排查'],
    body: mask(
      [
        '## 构建信息',
        job + ' · ' + analysis.result + ' · ' + new Date(entry.at).toLocaleString('zh-CN') + ' 生成',
        previous ? '上次成功构建 #' + previous.number : '',
        '## 日志证据',
        analysis.partial ? '仅分析了部分日志。' : '',
        evidence.map((x) => '    L' + x.line + ' ' + x.text).join('\n') || '未提取到明确证据。',
        '## 排查建议',
        guidance.unknown,
        guidance.fix,
        '## 验证步骤',
        guidance.verification,
        answer ? '## AI 建议（待核实）' : '',
        answer || '',
        '## 实际原因与解决方案',
        '待补充',
      ]
        .filter(Boolean)
        .join('\n\n'),
    ).slice(0, 50000),
  }
}
export function fromIncident(id: string, item: Incident): Article {
  return {
    ...blankArticle(id),
    title: mask(item.title).slice(0, 120),
    tags: ['故障排查', item.stage],
    body: mask(
      [
        '## 现象',
        item.title,
        '## 原因与排查过程',
        item.cause || '待补充',
        '## 解决方案',
        item.solution || '待验证',
      ].join('\n\n'),
    ),
  }
}
export function parseTags(value: string) {
  const found = new Map<string, string>()
  for (const tag of value.split(/[,，\s]+/).filter(Boolean)) found.set(tag.toLowerCase(), tag)
  return [...found.values()]
}
const validText = (s: string, max: number) => typeof s === 'string' && !!s.trim() && s.length <= max
export function validLibrary(list: Article[]) {
  return (
    Array.isArray(list) &&
    list.length <= 200 &&
    list.every(
      (a) =>
        a &&
        validText(a.id, 80) &&
        validText(a.title, 120) &&
        typeof a.language === 'string' &&
        Object.hasOwn(languages, a.language) &&
        validText(a.body, 50000) &&
        Array.isArray(a.tags) &&
        a.tags.length <= 10 &&
        a.tags.every((t) => validText(t, 24) && !/[,，\s]/.test(t)) &&
        parseTags(a.tags.join(' ')).length === a.tags.length &&
        typeof a.favorite === 'boolean' &&
        Number.isSafeInteger(a.updated) &&
        a.updated > 0 &&
        a.updated <= 8640000000000000,
    ) &&
    new Set(list.map((a) => a.id)).size === list.length &&
    JSON.stringify(list.map((a) => ({ ...a, favorite: false }))).length <= 800000
  )
}
export function searchArticles(list: Article[], query: string) {
  const words = [...new Set(query.toLowerCase().trim().split(/\s+/).filter(Boolean))]
  const matches: { article: Article; score: number }[] = []
  for (const article of list) {
    const title = article.title.toLowerCase()
    const tags = [languages[article.language], ...article.tags].join(' ').toLowerCase()
    const body = words.length ? article.body.toLowerCase() : ''
    let score = 0
    for (const word of words) {
      if (title.includes(word)) score += 5
      else if (tags.includes(word)) score += 3
      else if (body.includes(word)) score++
      else {
        score = -1
        break
      }
    }
    if (score >= 0) matches.push({ article, score })
  }
  return matches
    .sort(
      (a, b) =>
        b.score - a.score ||
        Number(b.article.favorite) - Number(a.article.favorite) ||
        b.article.updated - a.article.updated,
    )
    .map((m) => m.article)
}

// Mask each source before clipping, including credentials that straddle a snippet boundary.
export function references(articles: Article[], question: string) {
  if (!articles.length || articles.length > 4) throw Error('请选择 1 至 4 篇资料')
  const budget = Math.floor(11500 / articles.length)
  const words = question.toLowerCase().match(/[a-z0-9_.-]{2,}|[\u4e00-\u9fff]{2,}/g) || []
  const keywords = new Set(words)
  for (const word of words) {
    if (!/^[\u4e00-\u9fff]+$/.test(word)) continue
    for (let len = 6; len >= 2; len--)
      for (let i = 0; i + len <= word.length && keywords.size < 256; i++)
        keywords.add(word.slice(i, i + len))
  }
  const ranked = [...keywords].sort((a, b) => b.length - a.length)
  return articles
    .map((a, i) => {
      const heading =
        '[' + (i + 1) + '] ' + mask(a.title).slice(0, 150) + ' · ' + languages[a.language] + '\n'
      const text = mask(a.body)
      const lower = text.toLowerCase()
      const term = ranked.find((w) => lower.includes(w))
      const at = term ? lower.indexOf(term) : 0
      const size = budget - heading.length - 24
      const start = Math.max(0, Math.min(at - Math.floor(size / 3), text.length - size))
      return (
        heading +
        (start ? '[前文省略] ' : '') +
        text.slice(start, start + size) +
        (text.length > start + size ? ' [后文省略]' : '')
      )
    })
    .join('\n\n')
}
