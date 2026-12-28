import assert from 'node:assert/strict'
import { chromium } from 'playwright'
import { preview } from 'vite'

const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined })
const server = process.env.TEST_URL ? null : await preview({ preview: { host: '127.0.0.1', port: 0 } })
try {
  const page = await browser.newPage({ viewport: { width: 1440, height: 960 } })
  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))
  page.setDefaultTimeout(4000)
  const homepage = process.env.TEST_URL || server.resolvedUrls.local[0]
  const external = []
  await page.context().route('**/*', (route) => {
    if (!route.request().url().startsWith(homepage)) {
      external.push(route.request().url())
      return route.fulfill({ body: 'stub' })
    }
    return route.continue()
  })
  const btn = (name) => page.getByRole('button', { name, exact: true })
  const command = async (text) => {
    await page.keyboard.press('Control+k')
    await page.getByRole('dialog').getByRole('textbox').fill(text)
    await page.keyboard.press('Enter')
  }
  await page.goto(homepage)
  await btn('日志中心').click()
  await page.locator('input[type=file][accept*=".log"]').setInputFiles({
    name: 'demo.log',
    mimeType: 'text/plain',
    buffer: Buffer.from(
      'INFO traceId=ab start\nERROR traceId=ab bad\nCaused by: java.io.IOException: offline',
    ),
  })
  await btn('查看链路').click()
  await page.getByText(/链路时间线 · 2/).waitFor()
  assert.equal(await btn('交给 AI 分析').count(), 0)
  assert.doesNotMatch(await page.evaluate(() => JSON.stringify(localStorage)), /IOException/)
  await btn('工作首页').click()
  await btn('GitLab').click()
  await page.getByLabel('DEV', { exact: true }).fill('javascript:alert(1)')
  await btn('保存应用').click()
  await page.getByRole('alert').waitFor()
  await page.getByLabel('DEV', { exact: true }).fill('http://dev.example.invalid/')
  await page.getByLabel('PROD', { exact: true }).fill('https://prod.example.invalid/')
  await btn('保存应用').click()
  await page.reload()
  await btn('GitLab').click()
  await page.getByText('https://prod.example.invalid/', { exact: true }).waitFor()
  await page.keyboard.press('Escape')
  await command('todo 确认部署时间')
  await btn('确认部署时间').click()
  await command('note 联系测试人员')
  assert.equal(await page.getByLabel('随手记', { exact: true }).inputValue(), '联系测试人员')
  await btn('工作助手').click()
  await page.getByLabel('助手待办', { exact: true }).fill('检查接口响应')
  await btn('添加助手待办').click()
  await page.getByRole('dialog').getByRole('button', { name: '检查接口响应' }).click()
  await page.keyboard.press('Escape')
  await command('json')
  const input = page.getByRole('textbox', { name: '输入', exact: true })
  const output = page.getByRole('textbox', { name: '输出', exact: true })
  await input.click()
  await page.keyboard.insertText('{"number":9007199254740999}')
  await input.press('Control+Enter')
  await page.waitForFunction(() =>
    document.querySelector('.cm-content[aria-label="输出"]')?.textContent.includes('9007199254740999'),
  )
  await btn('折叠全部').click()
  await page.locator('.cm-foldPlaceholder').first().waitFor()
  await btn('展开全部').click()
  assert.equal(await page.locator('.cm-foldPlaceholder').count(), 0)
  const divider = page.getByRole('separator', { name: '调整输入区宽度' })
  const rect = await divider.boundingBox()
  await page.mouse.move(rect.x + 8, rect.y + 70)
  await page.mouse.down()
  await page.mouse.move(rect.x + 100, rect.y + 70, { steps: 4 })
  await page.mouse.up()
  assert.ok(Number(await divider.getAttribute('aria-valuenow')) > 50)
  await divider.press('Enter')
  assert.equal(await divider.getAttribute('aria-valuenow'), '50')
  await command('diff')
  await input.click()
  await page.keyboard.insertText('{"id":1}')
  const other = page.getByRole('textbox', { name: '对照内容' })
  await other.click()
  await page.keyboard.insertText('{"id":2}')
  await other.press('Control+Enter')
  await page.getByText('$.id  1 → 2').waitFor()
  await command('time 1735689600')
  assert.match(await output.innerText(), /2025-01-01T00:00:00/)
  await command('SQL')
  await input.click()
  await page.keyboard.insertText('select x from y')
  await input.press('Control+Enter')
  await page.waitForFunction(() =>
    document.querySelector('.cm-content[aria-label="输出"]')?.textContent.includes('SELECT'),
  )
  await command('xml')
  await input.click()
  await page.keyboard.insertText('<root><id>1</id></root>')
  await input.press('Control+Enter')
  assert.match(await output.innerText(), /\n  <id>/)
  await command('json')
  assert.equal(await input.innerText(), '{"number":9007199254740999}')
  await btn('工作首页').click()
  await btn('自定义布局').click()
  await page.getByRole('checkbox', { name: '最近使用' }).uncheck()
  await btn('完成').click()
  await btn('切换主题').click()
  await page.reload()
  assert.ok(await page.locator('html.dark').count())
  assert.equal(await page.getByText('最近使用', { exact: true }).count(), 0)
  assert.equal(
    await page.evaluate(() => JSON.stringify(localStorage).includes('9007199254740999')),
    false,
  )
  await btn('个人设置').click()
  const saved = page.waitForEvent('download')
  await btn('导出备份').click()
  const path = await (await saved).path()
  await page.locator('[type=file]').setInputFiles(path)
  await btn('确认替换').click()
  assert.deepEqual(external, [])
  const tab = page.context().waitForEvent('page')
  await command('prod GitLab')
  const popup = await tab
  await popup.waitForLoadState()
  assert.deepEqual(external, ['https://prod.example.invalid/'])
  await popup.close()
  for (const width of [1440, 1024, 768, 390, 320]) {
    await page.setViewportSize({ width, height: 860 })
    assert.ok(
      await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
      'overflow at ' + width,
    )
  }
  await btn('切换侧栏').click()
  await btn('应用导航').click()
  await btn('添加应用').click()
  await page.getByLabel('应用名称', { exact: true }).fill('服务网关')
  await page.getByLabel('默认', { exact: true }).fill('http://gateway.example.invalid/')
  await btn('保存应用').click()
  await page.getByText('服务网关', { exact: false }).first().waitFor()
  await btn('编辑 服务网关').click()
  await btn('删除应用').click()
  await btn('确认删除').click()
  assert.equal(await btn('编辑 服务网关').count(), 0)
  assert.deepEqual(errors, [])
  console.log('Browser checks passed')
} finally {
  await browser.close()
  await server?.close()
}
