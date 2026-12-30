import { test } from 'node:test'
import assert from 'node:assert/strict'
import {
  blankArticle,
  parseTags,
  fromIncident,fromDiagnostic,
  searchArticles,
  references,
  validLibrary,
} from '../src/knowledge.ts'
import { renderKnowledge } from '../src/renderKnowledge.ts'
import { initial, restore } from '../src/model.ts'
const a = { ...blankArticle('a'), title: '订单回调', body: '数据库连接池', tags: ['排查'] }
const b = {
  ...blankArticle('b', 'sql'),
  title: '示例',
  body: 'select id from orders; -- 订单回调',
  favorite: true,
}
test('Knowledge search ranks titles and combines tags, languages and content', () => {
  assert.deepEqual(parseTags('  SQL，sql  Mysql,索引  '), ['sql', 'Mysql', '索引'])
  assert.deepEqual(searchArticles([b, a], '订单'), [a, b])
  assert.deepEqual(searchArticles([b, a], '回调 连接池 排查'), [a])
  assert.deepEqual(searchArticles([a, b], 'SQL Orders'), [b])
  assert.deepEqual(searchArticles([a, b], ''), [b, a])
})
test('Markdown and code preview escape HTML and highlight only as text', () => {
  const html = renderKnowledge(
    '# Hello\n\n|a|b|\n|-|-|\n|x|y|\n\n<script>x</script>\n\n![image](https://invalid.test/a.png)\n\n[bad](javascript:alert(1))\n\n[ok](https://example.org)\n\n~~~sql\nSELECT 42;\n~~~',
    'markdown',
  )
  assert.match(html, /<h1>Hello/)
  assert.match(html, /<table>/)
  assert.match(html, /hljs-keyword/)
  assert.match(html, /noopener noreferrer/)
  assert.doesNotMatch(html, /<script|<img|href="javascript/i)
  assert.doesNotMatch(renderKnowledge('<img src=x>', 'xml'), /<img/)
  assert.match(renderKnowledge('echo "dev"', 'bash'), /hljs-/)
})
test('Incident notes are independent, and selected references are masked and limited', () => {
  const result = fromIncident('i', {
    title: '回调超时',
    cause: 'token=demo-secret',
    solution: '增加重试',
    stage: 'TEST',
    trace: 'tr-009',
  })
  assert.match(result.body, /增加重试/)
  assert.doesNotMatch(result.body, /demo-secret|tr-009/)
  const long = { ...a, body: 'password=do-not-copy\n' + 'x'.repeat(32000) + '连接池超时诊断' }
  const text = references([long, b, a, result], '如何分析连接池超时？')
  assert.ok(text.length <= 12000)
  assert.match(text, /连接池超时诊断/)
  assert.match(text, /\[4\] 回调超时/)
  assert.doesNotMatch(text, /do-not-copy|demo-secret/)
  assert.throws(() => references([a, a, a, a, a], ''))
})
test('Workspace validation is backward compatible and rejects duplicate, invalid or oversized entries', () => {
  const read = (knowledge) => restore(JSON.stringify({ ...initial(), pins: [], knowledge }), [])
  assert.equal(read(undefined).knowledge, undefined)
  assert.deepEqual(read([a, b]).knowledge, [a, b])
  for (const invalid of [
    [a, a],
    [{ ...a, language: '__proto__' }],
    [{ ...a, tags: ['A', 'a'] }],
    [{ ...a, body: 'z'.repeat(50001) }],
    [null],
  ])
    assert.throws(() => read(invalid))
  assert.ok(
    !validLibrary(
      Array.from({ length: 16 }, (_, i) => ({ ...a, id: String(i), body: 'x'.repeat(50000) })),
    ),
  )
})

test('Jenkins articles keep a stable identity, mask secrets and distinguish suggestions from solutions', () => {
  const report={
    entry:{id:'sample',job:'team/app',number:9,at:1720000000000,category:'依赖错误'},
    analysis:{result:'FAILURE',partial:true,evidence:[{line:17,text:'ERROR password=private123'}],
      guidance:{fix:'检查依赖版本',verification:'重新构建',unknown:'待核实'}},
    answer:'模型建议 token=private456'
  }
  const article=fromDiagnostic(report)
  assert.ok(validLibrary([article]))
  assert.equal(article.id,fromDiagnostic(report).id)
  assert.match(article.title,/team\/app #9/)
  assert.match(article.body,/L17/)
  assert.match(article.body,/待补充/)
  assert.doesNotMatch(article.body,/private123|private456/)
})
