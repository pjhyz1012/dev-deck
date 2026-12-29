// Isolated Compose test only. An in-memory echo service, never a system shell.
import ssh2 from 'ssh2'
const host = ssh2.utils.generateKeyPairSync('ed25519')
new ssh2.Server({ hostKeys: [host.private] }, (client) => {
  client.on('error', () => {})
  client.on('authentication', (ctx) => {
    if (ctx.username === 'demo') {
      if (ctx.method === 'password' && ctx.password === 'fixture-password') return ctx.accept()
      if (ctx.method === 'publickey' && ctx.key.algo === 'ssh-ed25519') {
        const key = ssh2.utils.parseKey(ctx.key.algo + ' ' + ctx.key.data.toString('base64'))
        if (!ctx.signature || key.verify(ctx.blob, ctx.signature) === true) return ctx.accept()
      }
    }
    ctx.reject(['password', 'publickey'])
  })
  client.on('ready', () => {
    client.on('session', (accept) => {
      const session = accept()
      session.on('pty', (ok) => ok?.())
      session.on('window-change', (ok) => ok?.())
      session.on('shell', (ok) => {
        const stream = ok()
        stream.on('error', () => {})
        stream.write('DevDeck test session\r\n')
        stream.on('data', (data) => stream.write(data))
      })
    })
  })
}).listen(2222, '0.0.0.0')
