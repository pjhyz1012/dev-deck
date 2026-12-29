import assert from 'node:assert/strict'
import ssh2 from 'ssh2'

export async function checkTerminal(page, btn, label) {
  let sent = 0,
    received = 0
  page.on('websocket', (ws) => {
    if (!ws.url().endsWith('/api/ssh/terminal')) return
    ws.on('framesent', ({ payload }) => {
      if (typeof payload === 'string' && JSON.parse(payload).type === 'input') sent++
    })
    ws.on('framereceived', ({ payload }) => {
      if (Buffer.isBuffer(payload)) received += payload.length
    })
  })
  const check = page.getByLabel('已通过可信渠道核对主机指纹')
  await btn('SSH 终端').click()
  await btn('添加主机').click()
  await label('主机名称').fill('SSH fixture')
  await label('主机分组').fill('TEST')
  await label('主机地址').fill('sshfixture')
  await label('SSH 端口').fill('2222')
  await label('SSH 用户名').fill('demo')
  await btn('读取主机指纹').click()
  await check.check()
  const fingerprint = await label('SHA256 指纹').inputValue()
  assert.match(fingerprint, /^SHA256:.{43}$/)
  await label('SHA256 指纹').fill('SHA256:' + 'a'.repeat(43))
  await check.check()
  await btn('保存主机').click()
  await btn('连接主机').click()
  await label('SSH 密码').fill('fixture-password')
  await btn('登录并连接').click()
  await page.getByText(/主机指纹发生变化/).waitFor()
  await btn('编辑主机').click()
  await label('SHA256 指纹').fill(fingerprint)
  await check.check()
  await btn('保存主机').click()
  await page.getByRole('dialog').waitFor({ state: 'hidden' })
  await page.reload()
  await btn('SSH 终端').click()
  for (const method of ['password', 'key']) {
    await btn('连接主机').click()
    if (method === 'password') await label('SSH 密码').fill('fixture-password')
    else {
      const key = ssh2.utils.generateKeyPairSync('ed25519', {
        cipher: 'aes256-ctr',
        passphrase: 'fixture-key',
      })
      await label('认证方式').selectOption('key')
      await label('选择私钥文件').setInputFiles({
        name: 'test.key',
        mimeType: 'text/plain',
        buffer: Buffer.from(key.private),
      })
      await label('私钥口令').fill('fixture-key')
    }
    await btn('登录并连接').click()
    await page.locator('.ssh .online, .ssh + [role=alert]').first().waitFor({ timeout: 20000 })
    assert.equal(
      await page
        .locator('.ssh + [role=alert]')
        .textContent({ timeout: 500 })
        .catch(() => null),
      null,
    )
    await page
      .locator('.xterm-rows')
      .getByText(/DevDeck test session/)
      .waitFor()
    await page.locator('.xterm-screen').click()
    assert(await page.locator('.xterm-helper-textarea').evaluate((el) => document.activeElement === el))
    sent = 0
    received = 0
    await page.keyboard.type('roundtrip', { delay: 30 })
    try {
      await page.waitForFunction(() =>
        document.querySelector('.xterm-rows')?.textContent.includes('roundtrip'),
      )
      console.log('Verified terminal echo', method, sent, received)
    } catch (e) {
      console.log(
        'Echo failed',
        method,
        sent,
        received,
        await page.locator('.ssh + [role=alert]').allTextContents(),
        await page.locator('.xterm-rows').evaluateAll((els) => els.map((el) => el.textContent.length)),
      )
      throw e
    }
    await btn('放大终端').click()
    await btn('还原终端').click()
    await page.keyboard.type('resized')
    await page.waitForFunction(
      () => document.querySelector('.xterm-rows')?.textContent.includes('resized'),
      undefined,
      { timeout: 4000 },
    )
    await btn('断开').click()
    await btn('连接主机').waitFor()
  }
  const data = await (await page.request.get(new URL('/api/ssh/hosts', page.url()).href)).text()
  assert(!/fixture-password|fixture-key|PRIVATE KEY/.test(data))
  page.once('dialog', (d) => d.accept())
  await btn('删除主机').click()
  await page.getByText('连接第一台主机', { exact: true }).waitFor()
  console.log('SSH fingerprint rejection, password, encrypted Ed25519, PTY and disconnect passed')
}
