import test from 'node:test'
import assert from 'node:assert/strict'
import { blankRequest, render, curlFor, importCurl, hasCredentials } from '../src/request.ts'
import { differences } from '../src/diff.ts'
import { transform, modes } from '../src/transforms.ts'
import { initial, restore } from '../src/model.ts'
const target = { id: 't', base: 'https://test.example.invalid/orders' }
const req = {
  ...blankRequest('t'),
  path: '/api/{{id}}',
  query: 'page=1\nfilter={{name}}\nfilter=a+b',
  headers: 'Authorization: Bearer {{auth}}\nX-Correlation-Id: 123',
}
test('each environment expands separately without mutating the template', () => {
  const one = render(req, 'id=20\nname=one & two\nauth=token1')
  const two = render(req, 'id=24\nname=hello\nauth=token2')
  assert.equal(one.path, '/api/20?page=1&filter=one+%26+two&filter=a%2Bb')
  assert.equal(one.headers.authorization, 'Bearer token1')
  assert.equal(two.headers.authorization, 'Bearer token2')
  assert.equal(req.path, '/api/{{id}}')
  assert.throws(() => render(req, 'id=9'))
  assert.throws(() => render({ ...blankRequest(), headers: 'Accept: x\naccept: y' }, ''))
  assert.equal(hasCredentials(req), false)
  assert.equal(hasCredentials({ ...req, headers: 'Authorization: Bearer literal' }), true)
  assert.equal(hasCredentials({ ...req, body: '{"password":"secret"}' }), true)
})
test('cURL roundtrip retains quotes, line breaks and literal dollars, rejects unsupported input', () => {
  const input = {
    ...blankRequest('t'),
    method: 'POST',
    headers: 'X-Demo: abc',
    path: '/v1',
    body: JSON.stringify({ name: "a'b$5" }, null, 2),
  }
  const request = render(input, '')
  assert.deepEqual(render(importCurl(curlFor(target.base, request), [target]), ''), request)
  for (const arg of ['-d @local.txt', '--config data', '; echo wrong', '-X TRACE', '--location']) {
    assert.throws(() => importCurl('curl ' + target.base + ' ' + arg, [target]))
  }
  assert.throws(() => importCurl('curl ' + target.base + '-other', [target]))
  assert.equal(
    importCurl('curl \\\n "' + target.base + '/find?q=1&l=2"', [target]).path,
    '/find?q=1&l=2',
  )
})
test('API favorites survive backups while malformed snapshots fail validation', () => {
  const data = initial()
  data.requests = [{ id: 'f', name: '订单', request: req, project: 'q' }]
  const read = () => restore(JSON.stringify(data), Object.keys(modes))
  assert.deepEqual(read(), data)
  data.requests[0].request = { ...req, method: 'invalid' }
  assert.throws(read)
})
test('JSON comparisons ignore object key order but preserve array order, types and 64-bit numbers', () => {
  assert.equal(differences('{"b":2,"a":1}', '{"a":1, "b": 2}'), 'JSON 内容一致')
  assert.match(differences('{"a":[1,2]}', '{"a":[2,1]}'), /\$\.a\[0\]/)
  assert.match(
    differences('{"id":9007199254740992}', '{"id":9007199254740993}'),
    /9007199254740992 → 9007199254740993/,
  )
  assert.match(differences('{"id":"1"}', '{"id":1}'), /"1" → 1/)
  assert.match(differences('{}', '{"__proto__":null}'), /缺失/)
  assert.match(differences('aa\nbb', 'aa\ncc'), /第 2 行/)
})
test('new toolbox actions convert UTF-8, html, query and diff', async () => {
  for (const id of ['hex', 'html']) {
    const text = '汉字🍎&<"\'>'
    assert.equal(await transform(id, await transform(id, text, 0), 1), text)
  }
  await assert.rejects(transform('hex', '01x', 1))
  const query = await transform('query', '?a=1&a=2&b=x+y&__proto__=x', 0)
  assert.deepEqual(JSON.parse(query).a, ['1', '2'])
  assert.equal(await transform('query', query, 1), 'a=1&a=2&b=x+y&__proto__=x')
  assert.match(await transform('diff', '{"x":1}', 0, '{"x":2}'), /\$\.x/)
})
