import MarkdownIt from 'markdown-it'
import hljs from 'highlight.js/lib/core'
import bash from 'highlight.js/lib/languages/bash'
import sql from 'highlight.js/lib/languages/sql'
import java from 'highlight.js/lib/languages/java'
import javascript from 'highlight.js/lib/languages/javascript'
import typescript from 'highlight.js/lib/languages/typescript'
import python from 'highlight.js/lib/languages/python'
import json from 'highlight.js/lib/languages/json'
import xml from 'highlight.js/lib/languages/xml'
import yaml from 'highlight.js/lib/languages/yaml'
import type { Language } from './knowledge.ts'

const formats = { bash, sql, java, javascript, typescript, python, json, xml, yaml }
for (const [name, lang] of Object.entries(formats)) hljs.registerLanguage(name, lang)
function color(text: string, lang: string): string {
  const language = lang === 'shell' ? 'bash' : lang
  if (language && hljs.getLanguage(language)) {
    return hljs.highlight(text, { language, ignoreIllegals: true }).value
  }
  return md.utils.escapeHtml(text)
}
// Markdown is untrusted. No raw HTML, inline resources, or executable link schemes.
const md = new MarkdownIt({ html: false, linkify: false, highlight: color }).disable('image')
md.validateLink = (url) => {
  try {
    const u = new URL(url)
    return ['https:', 'http:'].includes(u.protocol) && !u.username && !u.password
  } catch {
    return false
  }
}
md.renderer.rules.link_open = (tokens, i, options, _env, renderer) => {
  tokens[i].attrSet('rel', 'noopener noreferrer')
  tokens[i].attrSet('target', '_blank')
  return renderer.renderToken(tokens, i, options)
}
export function renderKnowledge(text: string, lang: Language): string {
  try {
    if (lang === 'markdown') return md.render(text)
    return '<pre><code>' + color(text, lang) + '</code></pre>'
  } catch {
    return '<pre>' + md.utils.escapeHtml(text) + '</pre>'
  }
}
