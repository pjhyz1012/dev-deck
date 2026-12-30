import { chromium } from 'playwright'
import { preview } from 'vite'
import { blank, stages } from '../src/environments.ts'
import { initial } from '../src/model.ts'
import assert from 'node:assert/strict'
import { mkdir } from 'node:fs/promises'

// Exercise the production server UI without access to any real integration.
const server = await preview({ preview: { host: '127.0.0.1', port: 0 } })
const browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || undefined })
try {
  const p = await browser.newPage({
    viewport: { width: 1440, height: 960 },
    deviceScaleFactor: process.env.SCREEN_DIR ? 1.5 : 1,
    timezoneId: 'Asia/Shanghai',
    locale: 'zh-CN',
  })
  p.setDefaultTimeout(7000)
  const errors = []
  p.on('pageerror', (e) => {
    errors.push(e.message)
    console.error(e)
  })
  const time = new Date('2026-12-28T10:35:00+08:00')
  await p.clock.setFixedTime(time)
  const w = initial()
  w.tasks = [
    '排查网关构建 #248 失败原因',
    '审核订单接口的合并请求',
    '整理下午联调的接口清单',
    '同步测试环境配置',
  ].map((title, i) => ({ id: 't' + i, title, done: i === 3 }))
  w.note = '14:00  接口联调 · 测试环境\n\n确认订单状态回调和超时重试逻辑，结束后更新接口文档。'
  w.recent = ['app-1', 'json', 'app-0', 'sql', 'app-4', 'time']
  for (const [i, a] of w.apps.entries()) {
    const url = 'https://' + a.name.toLowerCase() + '.example.invalid/'
    a.urls = i >= 4 ? { DEV: url + 'dev', TEST: url + 'test', PROD: url + 'prod' } : { 默认: url }
  }
  const list = ['企业服务总线 · API 网关', '订单服务', '统一认证中心'].map((name, i) => ({
    id: 'p' + i,
    name,
    gitlabId: '10' + i,
    jobPath: 'esb/api-gateway',
    agentProject: 'esb',
    agentJob: 'api-gateway',
    revision: 1,
  }))
  const builds = [
    'RUNNING',
    'FAILURE',
    'SUCCESS',
    'SUCCESS',
    'UNSTABLE',
    'SUCCESS',
    'SUCCESS',
    'SUCCESS',
    'SUCCESS',
    'SUCCESS',
    'SUCCESS',
    'SUCCESS',
  ].map((result, i) => ({
    number: 249 - i,
    result,
    timestamp: time.getTime() - [1, 19, 68, 113, 156, 205, 245, 340, 480, 565, 627, 702][i] * 60000,
    duration: (i === 0 ? 41 : 120 + i * 12) * 1000,
    url: 'https://example.invalid/build/' + (249 - i),
    taskId: i === 1 ? 782 : null,
  }))
  const changes = ['优化网关路由的缓存更新', '补充订单超时回归测试', '更新联调文档'].map((title, i) => ({
    number: '!' + (124 - i),
    title,
    author: 'Demo',
    date: time.toISOString(),
    url: 'https://example.invalid',
  }))
  list.push({
    id: 'p3',
    name: '未配置项目',
    jobPath: '',
    gitlabId: '',
    agentJob: '',
    agentProject: '',
    revision: 1,
  })
  const log =
    '[Pipeline] stage (Test)\n10:17:42  [INFO] Running RouteConfigTest\n10:17:45  [ERROR] expected: <200> but was: <404>\nFinished: FAILURE'
  const envs = ['API 网关', '订单服务', '统一认证中心', '消息中心']
    .flatMap((name, i) =>
      stages.map((stage, j) => {
        const version = ['2.8.', '1.5.', '3.1.', '1.7.'][i] + (j === 3 && i === 0 ? '2' : '3')
        return {
          ...blank(name, stage),
          id: 'e' + i + j,
          base: 'https://' + stage.toLowerCase() + '.example.invalid/s' + i,
          health: i === 1 && j === 1 ? 'DOWN' : i === 2 && j === 2 ? 'TIMEOUT' : 'UP',
          type: 'ACTUATOR',
          revision: 1,
          elapsed: 18 + i * 4 + j * 3,
          checkedAt: time.getTime(),
          detectedVersion: version,
          detectedCommit: i === 1 && j === 3 ? 'feb1241' : 'c30125' + i,
          docs: 'https://docs.example.invalid/',
        }
      }),
    )
    .filter((e) => e.id !== 'e32')
  const logCalls = []
  const debugCalls = []
  let verifyCount = 0
  const alerts = [
    { kind: 'build', title: '构建失败', detail: 'API 网关 · #248', target: '248', project: 'p0' },
    { kind: 'service', title: '服务恢复', detail: '订单服务 · TEST · UP', target: 'e11', project: 'p0' },
    {
      kind: 'review',
      title: '待审核 MR',
      detail: '网关 · !124 · 更新接口',
      target: '124',
      project: 'p0',
    },
  ].map((n, i) => ({ ...n, id: 'n' + i, unread: true, archived: false, at: +time - 60000 * i }))
  const savedWorkspaces = []
  const sent = []
  let enabled = true
  let watches=[]
  let rejectNext = false
  await p.route('**/*', async (route) => {
    const req = route.request()
    if (!req.url().startsWith(server.resolvedUrls.local[0])) {
      errors.push('External request')
      return route.abort()
    }
    if (!new URL(req.url()).pathname.startsWith('/api/')) return route.continue()
    const path = new URL(req.url()).pathname.slice(5)
    if(path==='ops/settings/check')return route.fulfill({status:502,headers:{'X-DevDeck-Error':'MYSQL_CERTIFICATE'}})
    if(path==='ops/settings')return route.fulfill({json:[
      {id:'test',kind:'mysql',label:'订单服务 · TEST',host:'mysql.intra',port:3306,database:'orders',user:'order_reader',tls:'verify',prefix:'',revision:'env',configured:true},
      {id:'cache',kind:'redis',label:'缓存 · TEST',host:'cache.intra',port:6379,database:'0',user:'cache_reader',tls:'verify',prefix:'orders:',revision:'new',configured:false}
    ]})
    if(path==='ops/sources')return route.fulfill({json:[
      {id:'test',kind:'mysql',label:'订单服务 · TEST',prefix:''},
      {id:'uat',kind:'mysql',label:'订单服务 · UAT',prefix:''},
      {id:'cache',kind:'redis',label:'缓存 · TEST',prefix:'orders:'}
    ]})
    if(path==='ops/mysql/query')return route.fulfill({json:req.postDataJSON().explain?
      {columns:['id','select_type','table','type','rows','Extra'],rows:[['1','SIMPLE','orders','ALL','2510','Using filesort']],elapsed:9,truncated:false}:
      {columns:['order_id','channel','amount','status'],rows:[['239681','Web','68.00','已完成'],['239682','App','268.00','待支付'],['239683','Web','58.00','待发货']],elapsed:16,truncated:false}})
    if(path==='ops/mysql/table')return route.fulfill({json:[
      {kind:'字段',name:'id',attributes:{COLUMN_TYPE:'bigint'}},
      {kind:'字段',name:'total',attributes:{COLUMN_TYPE:req.postDataJSON().source==='test'?'decimal(10,2)':'decimal(15,2)'}}
    ]})
    if(path==='ops/redis')return route.fulfill({json:{type:'string',ttl:30,size:9,value:'demo-only',limited:false}})
    if(path==='projects/p0/debug/api1/check')return route.fulfill({json:{status:200,elapsed:87,bytes:32}})
    if(path.startsWith('traces')){
      const source={id:'t1',revision:'rev',projectId:'p0',environment:'TEST',services:['esb-gateway','order-service'],url:'https://oap.intra/graphql',hasToken:true}
      if(path==='traces/sources')return route.fulfill({json:[source]})
      const entry={id:'report1',traceId:'tr-1024',at:+time,name:'企业服务总线 · API 网关 · TEST',imported:false,elapsed:942,errors:2}
      const spans=[
        {no:1,service:'esb-gateway',operation:'POST /v1/orders',type:'Entry',layer:'Http',offset:0,duration:942,error:true,parents:[]},
        {no:2,service:'esb-gateway',operation:'POST /orders',type:'Exit',layer:'Http',offset:66,duration:823,error:false,parents:[1]},
        {no:3,service:'order-service',operation:'POST /orders',type:'Entry',layer:'Http',offset:86,duration:787,error:true,parents:[2]},
        {no:4,service:'order-service',operation:'OrderMapper/find',type:'Exit',layer:'Database',offset:192,duration:602,error:false,parents:[3]}]
      const context={
        logs:{status:'OK',queried:2,services:2,events:[{node:4,level:'ERROR',signal:'TIMEOUT',exception:'SQLTimeoutException',offset:765}]},
        performance:{status:'ELEVATED',node:1,end:+time,baselineEnd:+time-86400000,partial:false,metrics:[
          {key:'calls',current:2210,baseline:2040,pairs:15,elevated:false},
          {key:'error',current:2.4,baseline:0.5,pairs:15,elevated:true},
          {key:'p95',current:748,baseline:173,pairs:15,elevated:true},
          {key:'p99',current:972,baseline:354,pairs:15,elevated:true}
        ]},
        release:{status:'done',at:+time-1800000,from:'v2.8.0',to:'v2.8.1',build:'248'}
      }
      return route.fulfill({json:path==='traces'?[entry]:{entry,summary:{start:+time-942,elapsed:942,errors:2,services:2,warnings:[],spans,context}}})
    }
    if (path.startsWith('reviews')) {
      const entry={id:'review1',kind:'merges',project:'企业服务总线 · API 网关',ref:'!124',sha:'3be74e392bda'+'a'.repeat(28),title:'优化网关路由的缓存更新',author:'Demo',pipeline:'success',files:2,findings:2,checks:2,at:+time}
      const paths=['gateway/src/main/java/com/demo/OrderController.java','db/migrations/V2__order.sql']
      const report={files:paths.map((path,i)=>({path,from:'',action:'修改',added:12+i,removed:3,incomplete:false})),limited:false,
        findings:[
          {level:'HIGH',path:paths[1],line:14,removed:false,reason:'可能删除数据或字段，先验证备份恢复、旧版本兼容与回滚方案。'},
          {level:'MEDIUM',path:paths[0],line:106,removed:true,reason:'接口映射有变动，核对请求方法、路径以及旧客户端兼容性。'}],
        impact:{groups:[{module:'gateway',area:'API',paths:[paths[0]]},{module:'db',area:'DATABASE',paths:[paths[1]]}],
          checks:['核对迁移后的数据。','回归接口的请求校验。'],references:[]}}
      if(req.method()==='PUT')return route.fulfill({json:{version:2,completed:req.postDataJSON().completed}})
      return route.fulfill({json:path==='reviews'&&req.method()==='GET'?[entry]:{entry,report,completed:[],version:1}})
    }
    if (path === 'projects/p0/changes/merges/124')
      return route.fulfill({
        json: {
          files: [
            {
              path: 'src/OrderController.java',
              from: '',
              added: 34,
              removed: 12,
              incomplete: false,
              action: '修改',
            },
            {
              path: 'db/migrations/V2__order.sql',
              from: '',
              added: 12,
              removed: 0,
              incomplete: false,
              action: '新增',
            },
          ],
          limited: false,
        },
      })
    if (path === 'reports')
      return route.fulfill({
        json:
          req.method() === 'GET'
            ? {
                settings: {
                  revision: 0,
                  daily: false,
                  weekdays: true,
                  dailyTime: '18:00',
                  weekly: false,
                  weekday: 5,
                  weeklyTime: '17:30',
                  project: '',
                  inbox: true,
                },
                entries: [],
                failed: false,
              }
            : {
                id: 'generated',
                title: '工作周报 · 2026-12-28 至 2026-12-28',
                at: +time,
                body: '个人完成（1）\n- 同步测试环境配置\n\n团队动态 · API 网关\n- 优化网关路由的缓存更新',
                automatic: false,
              },
      })
    if (path === 'system/status')
      return route.fulfill({
        json: [
          { key: 'database', label: '工作台数据库', configured: true, detail: '已读取 4 个项目' },
          { key: 'gitlab', label: 'GitLab', configured: true, detail: '3 个项目已绑定' },
          { key: 'jenkins', label: 'Jenkins', configured: true, detail: '3 个任务已绑定' },
          { key: 'agent', label: 'DevAgent', configured: true, detail: '3 个诊断映射' },
          { key: 'ai', label: 'AI 助手', configured: true, detail: '模型网关' },
          { key: 'loki', label: 'Loki', configured: true, detail: '1 个可用环境映射' },
          { key: 'services', label: '服务健康', configured: true, detail: '8 个允许地址' },
          { key: 'debug', label: 'API 调试', configured: true, detail: '2 个允许地址，1 个可写' },
          { key: 'hooks', label: '群机器人', configured: false, detail: '' },
        ],
      })
    if (path === 'notifications') {
      if (req.method() === 'PUT') {
        const { action, ids } = req.postDataJSON()
        for (const n of alerts.filter((n) => ids.includes(n.id))) {
          n.unread = action === 'unread'
          n.archived = action === 'archive'
        }
      }
      return route.fulfill({
        json: {
          items: alerts,
          checked: +time,
          busy: false,
          interval: 120,
          issues: [],
          channels: [],
          failedHooks: [],
        },
      })
    }
    if (path === 'notifications/scan') return route.fulfill({ status: 204 })
    if (path === 'workspace' && req.method() === 'PUT') {
      savedWorkspaces.push(req.postDataJSON())
      return route.fulfill({ json: { revision: savedWorkspaces.length + 1 } })
    }
    if (path === 'projects/p0/logs') {
      if (req.method() === 'GET') return route.fulfill({ json: ['TEST', 'PROD'] })
      logCalls.push(req.postDataJSON())
      const lines = [
        {
          service: 'orders',
          nanos: '1798423200517000000',
          text: JSON.stringify({
            traceId: 'tr-1024',
            level: 'ERROR',
            message: '订单回调超时 token=demo-private',
            stack_trace:
              'java.lang.IllegalStateException: callback\nCaused by: java.net.SocketTimeoutException: Read timed out\n  at shop.Order.send(Order.java:81)',
          }),
        },
        {
          service: 'gateway',
          nanos: '1798423200501000000',
          text: 'WARN traceId=tr-10245 请求超过 500 ms',
        },
        { service: 'gateway', nanos: '1798423200115000000', text: 'INFO traceId=tr-1024 收到订单请求' },
      ]
      return route.fulfill({ json: { lines, limited: false } })
    }
    if (path.endsWith('/release/compare')) {
      assert.equal(req.method(), 'GET')
      return route.fulfill({
        json: {
          commitCount: 2,
          fileCount: 1,
          sameRef: false,
          partial: false,
          commits: ['81fe260 · 修复网关超时重试', '090911f · 调整错误码'],
          files: ['修改 · src/Order.java'],
        },
      })
    }
    if (path.endsWith('/release/build/247')) {
      assert.equal(req.method(), 'GET')
      return route.fulfill({
        json: { number: 247, result: ++verifyCount === 2 ? 'FAILURE' : 'SUCCESS' },
      })
    }
    if (path === 'projects/p0/debug')
      return route.fulfill({
        json: [
          {
            id: 'api1',
            name: '订单服务',
            stage: 'TEST',
            revision: 1,
            writable: true,
            base: 'https://test.example.invalid/orders',
          },
          {
            id: 'api2',
            name: '订单服务',
            stage: 'PROD',
            revision: 1,
            writable: false,
            base: 'https://prod.example.invalid/orders',
          },
        ],
      })
    if (path.startsWith('projects/p0/debug/')) {
      const payload = req.postDataJSON()
      debugCalls.push(payload)
      const failed = payload.path === '/missing'
      const prod = path.endsWith('api2')
      return route.fulfill({
        json: {
          status: failed ? 404 : 200,
          elapsed: prod ? 95 : 72,
          bytes: 173,
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify(
            failed
              ? { message: '找不到订单', token: 'hide-me' }
              : {
                  code: 200,
                  data: { orderId: 10086, status: prod ? 'PAID' : 'PENDING', amount: '198.00' },
                },
          ),
        },
      })
    }
    if (path === 'projects/p0/environments/preview') {
      assert.equal(req.postDataJSON().base, 'https://orders.intra/service')
      return route.fulfill({json:{health:'UP',detail:'HTTP 200 · UP',elapsed:32,version:'2.1.0',commit:'ab123cd'}})
    }
    if (path === 'projects/p0/environments')
      return route.fulfill({ json: { entries: envs, bases: envs.map((e) => e.base) } })
    if (path.startsWith('projects/p0/environments/') && req.method() === 'POST') {
      const item = envs.find((e) => path.endsWith('/' + e.id + '/check'))
      if (item) return route.fulfill({ json: { ...item, health: 'UP' } })
    }
    if (path === 'assistant') {
      if (req.method() === 'GET')
        return route.fulfill({
          json: { enabled, model: 'DevDeck Demo', origin: 'https://ai.example.invalid/' },
        })
      sent.push(req.postDataJSON())
      if (rejectNext) {
        rejectNext = false
        return route.fulfill({ status: 429 })
      }
      return route.fulfill({
        json: {
          answer:
            '构建 #248 中 RouteConfigTest 返回了 404，预期为 200。\n\n建议先核对测试环境的路由配置，再单独重跑失败用例。',
        },
      })
    }
    if (path.startsWith('projects/p1/')) return route.fulfill({ status: 502 })
    if (path.startsWith('projects/p2/')) return route.fulfill({ json: [] })
    const entry={id:'d1',job:'esb/api-gateway',number:248,at:+time,category:'自动化测试失败'}
    const report={entry,analysis:{result:'FAILURE',duration:82000,previous:{number:247,duration:126000,timestamp:+time-3600000},
      evidence:[{line:104,text:'AssertionFailedError: RouteConfigTest expected: <200> but was: <404>'}],
      guidance:{fix:'打开测试报告，定位第一个失败用例及实际值与期望值的差异。',verification:'先复测该用例，再验证完整测试集。',unknown:'根据首条匹配日志归类，需结合失败阶段验证，可能存在其他原因。'}}}
    if(path==='diagnostics/automation'){
      if(req.method()==='PUT'){
        const input=req.postDataJSON()
        watches=input.enabled?[{id:'w1',projectId:input.projectId,unstable:input.unstable,path:entry.job}]:[]
      }
      return route.fulfill({json:{connection:'v1',interval:120,watches}})
    }
    if (path.startsWith('center/')) {
      const row = {origin:'build',id:'d1',at:+time,headline:'esb/api-gateway #248',detail:'自动化测试失败',attention:true,tags:['自动化测试失败'],notes:null}
      const saved = {...row,id:'d2',at:+time-3600000,headline:'esb/api-gateway #240',notes:{
        title:'路由配置更新后集成测试返回 404',cause:'测试夹具引用了旧路径',solution:'同步更新路由和测试请求路径。',verification:'网关集成测试通过。',revision:'rev',savedAt:+time-300000}}
      const items=[row,{...row,origin:'trace',id:'report1',headline:'API 网关 · tr-1024',detail:'942 ms · 2 个异常节点',tags:['超时']},
        {...row,origin:'review',id:'review1',headline:'企业服务总线 · API 网关 !124',detail:'2 个文件 · 2 条发现',tags:['接口映射有变动']},saved]
      if (path==='center/search' && req.postDataJSON().cases) {
        const items=req.postDataJSON().keyword==='超时'?[{...saved,notes:{...saved.notes,title:'订单回调超时',cause:'连接池排队',solution:'调整并发上限并优化慢查询',verification:'压测通过'}}]:[]
        return route.fulfill({json:{items}})
      }
      if (path==='center/search') return route.fulfill({json:{page:1,stats:{total:4,build:2,trace:1,review:1,cases:1,attention:4},items}})
      return route.fulfill({json:path==='center/build/d1/similar'?[{item:saved,reasons:row.tags}]:[]})
    }
    const past={...entry,id:'d2',number:240,automatic:true,at:+time-3600000}
    const data = {
      'diagnostics/d1/similar':[{entry:past,sameJob:true,sameEvidence:true}],
      'diagnostics/d2':{...report,entry:past},
      'diagnostics/d2/similar':[],
      'assistant/settings':{url:'https://ai.intra/v1',model:'DevDeck Demo',enabled:true,online:true,hasKey:true,revision:'a1'},
      diagnostics:req.method()==='POST'?report:[entry],
      'diagnostics/d1':report,
      session: { username: 'demo', token: 'demo' },
      workspace: { revision: 1, data: w },
      projects: list,
      connections: { gitlab: true, jenkins: true, agent: true },
      jenkins:{settings:{url:'https://jenkins.intra',username:'devdeck',revision:'v1',ready:true,online:true},grants:[{id:'g1',path:'orders-test',at:1}]},
      'jenkins/jobs':[{path:'后端服务',kind:'FOLDER'},{path:'orders-test',kind:'JOB'},{path:'service-api',kind:'JOB'},{path:'gateway-dev',kind:'DISABLED'}],
      'jenkins/runs':[{id:'r1',owner:'demo',connection:'v1',path:'orders-test',number:39,queue:127,state:'SUCCESS',at:+time}],
      'jenkins/grants/g1':{path:'orders-test',fields:[{name:'BRANCH',type:'STRING',initial:'main',choices:[]}]},
      'ssh/hosts': [{id:'test',revision:'rev',host:'dev.intra',username:'deploy',port:22,name:'订单服务 01',group:'测试环境',fingerprint:'SHA256:'+'a'.repeat(43)}],
      'projects/p0/builds': builds,
      'projects/p0/git/commits': changes,
      'projects/p0/git/merges': changes,
      'projects/p0/builds/248/log': { text: log, next: log.length, more: false },
      'projects/p0/builds/248/diagnosis': { taskId: 782, status: 'SUCCEEDED', report: '检查路由映射' },
    }[path]
    if (!data) {
      errors.push(path)
      return route.abort()
    }
    await route.fulfill({ json: data })
  })
  const btn = (name) => p.getByRole('button', { name, exact: true })
  const shot = async (key) => {
    if (!process.env.SCREEN_DIR) return
    await mkdir(process.env.SCREEN_DIR, { recursive: true })
    await p.mouse.move(1, 1)
    await p.evaluate(() => document.fonts.ready)
    await p.waitForTimeout(450)
    const viewport = p.viewportSize()
    const height = await p.evaluate(() => document.documentElement.scrollHeight)
    if (viewport.width > 900 && height > viewport.height)
      await p.setViewportSize({ ...viewport, height })
    await p.screenshot({
      path: process.env.SCREEN_DIR + '/DevDeck-230-' + key + '.png',
      animations: 'disabled',
      fullPage: true,
      caret: 'hide',
    })
    await p.setViewportSize(viewport)
  }
  const checkWidths = async (screen) => {
    for (const width of [320, 390, 768, 920, 1024, 1280, 1440]) {
      await p.setViewportSize({ width, height: 960 })
      const overflow = await p.evaluate(() => document.documentElement.scrollWidth - innerWidth)
      if (overflow > 0) errors.push(screen + ' overflow at ' + width + ': ' + overflow)
    }
  }
  await p.goto(server.resolvedUrls.local[0])
  await btn('查看构建 #248 日志').waitFor()
  await p.getByText('82%', { exact: true }).waitFor()
  await shot('Home')
  await btn('AI 研发中心').click()
  await btn('预览并复核').waitFor()
  await btn('本地诊断').click()
  await btn('预览并复核').waitFor()
  await btn('自动诊断').click()
  await p.getByLabel('触发条件').selectOption('all')
  await checkWidths('diagnosis preferences')
  await btn('保存自动诊断').click()
  await p.getByRole('dialog').waitFor({state:'hidden'})
  assert.equal(watches[0].unstable,true)
  await p.getByText('esb/api-gateway #240',{exact:true}).click()
  await btn('返回当前报告').click()
  await checkWidths('diagnostics')
  await shot('Diagnostics')
  await btn('诊断中心').click()
  await p.getByText('查看处理经验',{exact:true}).click()
  await p.getByText('网关集成测试通过。',{exact:true}).waitFor()
  await checkWidths('diagnostic center')
  assert.equal(await btn('返回列表').isVisible(),false)
  await shot('Center')
  await btn('记录案例').click()
  await checkWidths('case editor')
  await btn('取消').click()
  await p.setViewportSize({width:320,height:800})
  await p.getByRole('button',{name:/API 网关 · tr-1024/}).click()
  await shot('CenterMobile')
  await btn('返回列表').click()
  await p.setViewportSize({width:1440,height:960})
  await btn('打开原报告').click()
  await p.getByRole('heading',{name:'tr-1024'}).waitFor()
  await btn('构建诊断').click()
  await btn('保存到知识库').click()
  assert.match(await p.getByLabel('资料正文').inputValue(), /RouteConfigTest/)
  await btn('取消').click()
  await btn('AI 研发中心').click()
  await btn('链路诊断').click()
  await btn('查看节点 3').waitFor()
  await checkWidths('traces')
  await shot('Traces')
  await p.setViewportSize({width:390,height:850})
  for (const title of await p.locator('.trace-heading > .grow').all()) {
    assert.ok((await title.boundingBox()).width>280, 'trace heading must keep its own row')
  }
  await shot('TracesMobile')
  await p.setViewportSize({width:1440,height:960})
  await p.getByText('748 ms',{exact:true}).waitFor()
  await p.getByText(/计划 v2.8.0 → v2.8.1/).waitFor()
  await p.locator('.event-link').click()
  assert.equal(await btn('查看节点 4').getAttribute('aria-pressed'),'true')
  await p.getByLabel('性能基线').selectOption('7')
  await btn('编辑连接').click()
  await checkWidths('trace connection')
  await btn('关闭').click()
  await btn('查看节点 3').click()
  await p.getByLabel('仅异常').check()
  assert.equal(await p.locator('.span-row').count(),2)
  await btn('上游 #2').click()
  await btn('下游 #3').waitFor()
  await btn('AI 分析').click()
  assert.doesNotMatch(await p.getByLabel('参考资料',{exact:true}).inputValue(),/tr-1024|esb-gateway|order-service|v2.8.1/)
  assert.match(await p.getByLabel('参考资料',{exact:true}).inputValue(),/SQLTimeoutException/)
  await btn('关闭').click()
  await btn('保存到知识库').click()
  assert.match(await p.getByLabel('资料正文').inputValue(),/order-service/)
  await btn('取消').click()
  await btn('AI 研发中心').click()
  await btn('代码审查').click()
  await btn('开始审查').click()
  await p.getByText('新 L14',{exact:true}).waitFor()
  await checkWidths('code review')
  await shot('Review')
  await p.setViewportSize({width:390,height:860})
  await shot('ReviewMobile')
  await p.setViewportSize({width:1440,height:960})
  await btn('影响范围').click()
  await p.getByText(/gateway · 接口契约/).waitFor()
  await checkWidths('change impact')
  await btn('回归清单').click()
  await p.getByText('核对迁移后的数据。').click()
  await p.getByText('1 / 2',{exact:true}).waitFor()
  await btn('导入差异').click()
  await checkWidths('diff import')
  await btn('取消').click()
  await btn('构建诊断').click()
  await btn('预览并复核').click()
  assert.match(await p.getByLabel('发送资料').inputValue(), /RouteConfigTest/)
  await btn('取消').click()
  await btn('模型设置').click()
  await p.getByLabel('模型名称').waitFor()
  await checkWidths('model settings')
  await btn('关闭').click()
  await btn('Jenkins 构建').click()
  await btn('授权构建').waitFor()
  assert.equal(await btn('刷新历史').isVisible(),false)
  await checkWidths('jenkins jobs')
  await shot('Jenkins')
  await btn('发起构建').click()
  await p.getByLabel('BRANCH',{exact:true}).waitFor()
  await btn('核对构建').click()
  await checkWidths('confirm Jenkins build')
  await btn('取消').click()
  await btn('操作历史').click()
  await btn('查看日志').waitFor()
  await checkWidths('Jenkins history')
  await btn('SSH 终端').click()
  await btn('连接主机').waitFor()
  await checkWidths('ssh')
  await shot('SSH')
  await btn('连接主机').click()
  await p.getByLabel('认证方式',{exact:true}).selectOption('key')
  await checkWidths('ssh credentials')
  await btn('取消').click()
  await btn('编辑主机').click()
  await p.getByLabel('主机地址',{exact:true}).fill('other.intra')
  assert.equal(await p.getByLabel('SHA256 指纹',{exact:true}).inputValue(),'')
  assert.equal(await btn('保存主机').isDisabled(),true)
  await checkWidths('ssh host')
  await btn('取消').click()
  await btn('数据与运维').click()
  await btn('数据源管理').click()
  await btn('编辑 订单服务 · TEST').waitFor()
  await checkWidths('source list')
  await shot('Sources')
  await btn('编辑 订单服务 · TEST').click()
  const connectionPassword=p.getByLabel('连接密码',{exact:true})
  assert.equal(await connectionPassword.inputValue(),'')
  const readAccount=p.getByLabel('只读账号',{exact:true})
  await readAccount.fill('RoOt')
  await p.getByText(/不支持 root/).waitFor()
  assert.ok(await btn('测试连接').isDisabled())
  assert.ok(await btn('保存数据源').isDisabled())
  await readAccount.fill('order_reader')
  await btn('测试连接').click()
  await p.getByText(/证书校验失败/).waitFor()
  await p.getByLabel('主机',{exact:true}).fill('mysql2.intra')
  assert.equal(await connectionPassword.evaluate(el=>el.required),true)
  await shot('SourceEditor')
  await btn('关闭').click()
  await btn('新增数据源').click()
  await btn('Redis').click()
  await p.getByLabel('键前缀',{exact:true}).waitFor()
  await checkWidths('source editor')
  await btn('关闭').click()
  await btn('MySQL 查询').click()
  const sqlInput=p.getByRole('textbox',{name:'只读 SQL'})
  await sqlInput.click()
  await p.keyboard.insertText('SELECT order_id, channel, amount, status FROM orders ORDER BY order_id DESC LIMIT 10')
  await btn('运行查询').click()
  await p.getByText('239681').waitFor()
  await checkWidths('sql')
  await shot('Operations')
  const csv=p.waitForEvent('download')
  await btn('导出 CSV').click()
  assert.equal((await csv).suggestedFilename(),'devdeck-results.csv')
  await btn('执行计划').click()
  await p.getByText(/全表扫描/).waitFor()
  await btn('表结构对比').click()
  await p.getByLabel('基准表').fill('orders')
  await btn('比较结构').click()
  await p.getByText(/1 项差异/).waitFor()
  await checkWidths('schema')
  await btn('Redis 查询').click()
  await p.getByLabel('完整键名').fill('orders:1')
  await btn('读取键').click()
  await p.getByText('demo-only').waitFor()
  await checkWidths('redis')
  await btn('连通性').click()
  await btn('检查连通性').click()
  await p.getByText('HTTP 200',{exact:true}).waitFor()
  await checkWidths('reachability')
  await btn('MySQL 查询').click()
  await btn('存入脚本库').click()
  await p.getByLabel('脚本名称').fill('查询最近订单')
  await btn('保存脚本').click()
  await checkWidths('scripts')
  await btn('载入查询').click()
  await sqlInput.waitFor()
  assert.match(await sqlInput.innerText(),/order_id/)
  assert.equal(await btn('导出 CSV').count(),0)
  await btn('工作首页').click()
  await btn('自定义布局').click()
  await btn('开发调试').click()
  await checkWidths('editor')
  await shot('Layout')
  await btn('完成').click()
  await p.locator('.dashboard > .feed.wide:first-child').waitFor()
  await checkWidths('development')
  await btn('快捷操作 API 调试').waitFor()
  await btn('个人设置').click()
  await btn('验证 GitLab').click()
  await p.getByText('读取成功', { exact: true }).waitFor()
  await checkWidths('settings')
  await shot('Settings')
  await btn('自定义布局').click()
  await btn('恢复默认').click()
  await btn('完成').click()
  await btn('工作首页').click()
  await btn('查看构建 #248 日志').waitFor()
  await checkWidths('home')
  await p.setViewportSize({ width: 390, height: 844 })
  await shot('Mobile')
  await p.setViewportSize({ width: 1440, height: 960 })
  await btn('打开消息中心').click()
  await p.getByText('3 条未读').waitFor()
  await checkWidths('notifications')
  await shot('Notifications')
  await p.getByLabel('消息分类').selectOption('build')
  await btn('归档').click()
  await btn('已归档').click()
  await btn('移回收件箱').click()
  await btn('收件箱').click()
  await btn('标为未读').click()
  await btn('当前列表标为已读').click()
  await p.getByText('2 条未读').waitFor()
  assert.equal(alerts[0].unread, false)
  assert.equal(alerts[1].unread, true)
  await btn('工作首页').click()
  await btn('工作助手').click()
  await shot('Assistant')
  await btn('AI 助手').click()
  await btn('构建分析').click()
  const context = p.getByLabel('参考资料', { exact: true })
  const question = p.getByLabel('问题', { exact: true })
  await btn('读取日志片段').click()
  await p.waitForFunction(() => document.querySelector('#ai-source')?.value.includes('404'))
  await shot('AI')
  await context.fill((await context.inputValue()) + '\ntoken=demoSecret')
  await btn('预览发送内容').click()
  await btn('返回修改').click()
  assert.doesNotMatch(await context.inputValue(), /demoSecret/)
  await btn('预览发送内容').click()
  assert.equal(sent.length, 0)
  rejectNext = true
  await btn('确认发送').click()
  await p.getByText(/请求过于频繁/).waitFor()
  await btn('确认发送').click()
  await btn('追问').waitFor()
  assert.equal(sent.length, 2)
  assert.equal(sent[1].confirmed, true)
  assert.match(sent[1].context, /404/)
  assert.doesNotMatch(JSON.stringify(sent), /demoSecret|联调|fix workflow/)
  await shot('Answer')
  await btn('追问').click()
  assert.match(await context.inputValue(), /404/)
  await btn('清空会话').click()
  assert.equal(await context.inputValue(), '')
  await btn('提交总结').click()
  assert.match(await context.inputValue(), /优化网关路由/)
  await btn('工作日报').click()
  assert.match(await context.inputValue(), /审核订单接口/)
  assert.doesNotMatch(await context.inputValue(), /同步测试环境配置|确认订单状态/)
  await p.setViewportSize({ width: 320, height: 720 })
  assert.ok(await p.getByRole('dialog').evaluate((el) => el.scrollWidth <= el.clientWidth))
  await p.setViewportSize({ width: 1440, height: 960 })
  await btn('自由提问').click()
  await question.fill('Jenkins 怎么查失败记录？')
  await btn('预览发送内容').click()
  await btn('确认发送').click()
  await btn('追问').waitFor()
  assert.equal(sent[2].context, '')
  await btn('工作概览').click()
  enabled = false
  await btn('AI 助手').click()
  await p.getByText('尚未配置 AI 助手').waitFor()
  enabled = true
  await btn('工作概览').click()
  await p.getByRole('button', { name: /查看报告/ }).click()
  await p.getByText('检查路由映射').waitFor()
  await btn('关闭').click()
  await checkWidths('projects')
  await shot('Projects')
  await btn('趋势查看构建 #248').click()
  await p.getByText(/Finished: FAILURE/).waitFor()
  await btn('AI 故障排查').click()
  assert.match(await context.inputValue(), /上一次成功构建 #247/)
  await btn('关闭').click()
  await btn('待合并 MR').click()
  await btn('分析变更 !124').click()
  await p.getByText(/涉及数据库变更/).waitFor()
  await shot('Change')
  await btn('AI 评审建议').click()
  assert.match(await context.inputValue(), /OrderController/)
  assert.equal(sent.length, 3)
  await btn('关闭').click()
  await btn('最近构建').click()
  await btn('工作报告').click()
  await btn('生成周报').click()
  await p.getByLabel('报告正文').waitFor()
  await p.getByLabel('日报', { exact: true }).check()
  await checkWidths('reports')
  await shot('Reports')
  await btn('AI 润色').click()
  assert.match(await context.inputValue(), /个人完成/)
  assert.equal(sent.length, 3)
  await btn('关闭').click()
  await btn('环境管理').click()
  await btn('订单服务 TEST').waitFor()
  await shot('Environments')
  await btn('添加服务').click()
  const envField = name => p.getByLabel(name,{exact:true})
  await envField('服务名称').fill('订单服务')
  await envField('服务地址').fill('https://orders.intra/service/')
  await envField('检查方式').selectOption('ACTUATOR')
  await envField('API 调试权限').selectOption('WRITE')
  await envField('确认允许写入').check()
  await btn('测试连接').click()
  await p.getByText(/仅预览，未写入记录/).waitFor()
  await checkWidths('service editor')
  await shot('ServiceEditor')
  await envField('服务地址').fill('https://orders.intra/another')
  assert.equal(await envField('API 调试权限').inputValue(),'NONE')
  assert.equal(await p.getByText(/仅预览，未写入记录/).count(),0)
  await btn('取消').click()
  await checkWidths('environments')
  await btn('查看异常').click()
  assert.equal(await btn('API 网关 TEST').count(), 0)
  await btn('订单服务 TEST').click()
  await p.getByRole('link', { name: 'Swagger' }).waitFor()
  await btn('立即检查').click()
  await p.getByText(/已恢复 · 订单服务 TEST/).waitFor({ state: 'attached' })
  await btn('关闭').click()
  await btn('版本对比').click()
  await p.getByText('提交不同', { exact: true }).waitFor()
  await p.getByText('版本不同', { exact: true }).waitFor()
  await shot('Compare')
  await checkWidths('comparison')
  await p.getByLabel('筛选服务').selectOption('diff')
  assert.equal(await btn('统一认证中心 PROD').count(), 0)
  await btn('健康概览').click()
  await btn('消息中心 UAT').click()
  assert.equal(await p.getByLabel('服务名称', { exact: true }).inputValue(), '消息中心')
  assert.equal(await p.getByLabel('部署环境').inputValue(), 'UAT')
  await btn('取消').click()
  await btn('检查全部').click()
  await p.getByText(/已恢复 · 统一认证中心 UAT/).waitFor()
  await p.getByLabel('环境所属项目').selectOption('p1')
  await p.getByRole('alert').waitFor()
  assert.equal(await btn('订单服务 TEST').count(), 0)
  await p.getByLabel('环境所属项目').selectOption('p0')
  await btn('订单服务 TEST').waitFor()
  await btn('工作首页').click()
  await btn('查看构建 #248 日志').click()
  await p.getByText('Finished: FAILURE', { exact: false }).waitFor()
  await btn('关闭').click()
  await btn('工作首页').click()
  await btn('最近提交').click()
  await p.getByText('优化网关路由的缓存更新', { exact: true }).waitFor()
  await p.getByLabel('首页项目').selectOption('p1')
  await p.getByText(/远端服务响应异常/).waitFor()
  await p.getByLabel('首页项目').selectOption('p2')
  await p.getByText('当前项目暂无记录').waitFor()
  await p.getByLabel('首页项目').selectOption('p3')
  await p.getByText('请在项目中填写 GitLab 数字项目 ID').waitFor()
  await btn('最近构建').click()
  await p.getByText('请在项目中填写 Jenkins 任务路径').waitFor()
  await p.getByLabel('首页项目').selectOption('p0')
  await btn('查看构建 #248 日志').waitFor()
  await btn('API 调试').click()
  const field = (name) => p.getByLabel(name, { exact: true })
  await field('请求路径').fill('/v1/orders/{{orderId}}')
  await field('请求参数').fill('include=items')
  await btn('环境变量').click()
  await field('环境变量').fill('orderId=10086\ntoken=private-demo')
  await btn('请求头').click()
  await field('请求头').fill('Authorization: Bearer {{token}}')
  await btn('收藏请求').click()
  await field('收藏名称').fill('查询订单详情')
  await btn('保存收藏').click()
  await btn('发送').click()
  await p
    .getByText(/PENDING/)
    .first()
    .waitFor()
  assert.equal(debugCalls[0].path, '/v1/orders/10086?include=items')
  assert.equal(debugCalls[0].headers.authorization, 'Bearer private-demo')
  await field('调试环境').selectOption('api2')
  await btn('环境变量').click()
  assert.equal(await field('环境变量').inputValue(), '')
  await field('环境变量').fill('orderId=10086\ntoken=prod-demo')
  await btn('发送').click()
  await btn('取消').click()
  assert.equal(debugCalls.length, 1)
  await field('调试环境').selectOption('api1')
  await btn('请求参数').click()
  await field('对比环境').selectOption('api2')
  await btn('对比响应').click()
  await btn('确认发送').click()
  await p.getByText(/\$\.data\.status/).waitFor()
  assert.equal(debugCalls[2].headers.authorization, 'Bearer prod-demo')
  await shot('Api')
  await checkWidths('debug')
  await btn('导出 cURL').click()
  const curl = await field('cURL 命令').inputValue()
  assert.match(curl, /10086/)
  await btn('关闭').click()
  await btn('导入 cURL').click()
  await field('cURL 命令').fill(curl)
  await btn('解析导入').click()
  assert.equal(debugCalls.length, 3)
  await btn('收藏请求').click()
  await p.getByText(/请先将凭据/).waitFor()
  await field('调试环境').selectOption('api2')
  assert.equal(await field('调试环境').inputValue(), 'api1')
  await btn('新请求').click()
  await field('请求路径').fill('/missing')
  await btn('发送').click()
  await btn('交给 AI 分析').click()
  await btn('AI 助手').waitFor()
  assert.doesNotMatch(await context.inputValue(), /hide-me/)
  assert.match(await context.inputValue(), /HTTP 404/)
  await btn('关闭').click()
  await btn('历史').click()
  await btn('清空历史').click()
  await btn('收藏').click()
  await p.getByRole('button', { name: /^查询订单详情/ }).click()
  assert.equal(await field('请求路径').inputValue(), '/v1/orders/{{orderId}}')
  assert.ok(savedWorkspaces.some((snapshot) => snapshot.data.requests?.length === 1))
  assert.doesNotMatch(JSON.stringify(savedWorkspaces), /private-demo|prod-demo|hide-me/)
  await btn('日志中心').click()
  await btn('查询日志').click()
  await p.getByText('java.net.SocketTimeoutException: Read timed out', { exact: true }).waitFor()
  assert.deepEqual(logCalls[0], { stage: 'TEST', minutes: 60, keyword: '' })
  assert.doesNotMatch(await p.locator('main').innerText(), /demo-private/)
  await shot('Logs')
  await btn('查看原文').click()
  assert.match(await p.locator('main').innerText(), /demo-private/)
  await btn('查看解析').click()
  await checkWidths('logs')
  await field('筛选日志').fill('回调')
  assert.equal(await p.locator('.event').count(), 1)
  await p.locator('.event mark').getByText('回调').waitFor()
  const prior = sent.length
  await btn('交给 AI 分析').click()
  assert.match(await context.inputValue(), /SocketTimeoutException/)
  assert.doesNotMatch(await context.inputValue(), /demo-private/)
  assert.equal(sent.length, prior)
  await btn('关闭').click()
  await btn('查看链路').click()
  assert.equal(await p.locator('.event').count(), 2)
  assert.match(await p.locator('.event').first().innerText(), /收到订单请求/)
  await btn('按 TraceId 重新查询').click()
  await p.getByText(/链路时间线 · 2/).waitFor()
  assert.equal(logCalls[1].keyword, 'tr-1024')
  await btn('记录排查').click()
  assert.equal(await field('TraceId').inputValue(), 'tr-1024')
  await field('问题标题').fill('订单回调异常')
  await field('解决方案').fill('调整连接池并回归')
  await p.getByLabel(/标记已解决/).check()
  await btn('保存记录').click()
  await btn('排查记录 (1)').click()
  await p.getByText('订单回调异常').waitFor()
  await btn('AI 复核').click()
  assert.match(await context.inputValue(), /调整连接池并回归/)
  assert.doesNotMatch(await context.inputValue(), /tr-1024|demo-private/)
  await btn('预览发送内容').click()
  await btn('确认发送').click()
  await btn('编辑回答').click()
  await field('编辑回答').fill('检查回调重试 token=hidden-private')
  await btn('写入排查草稿').click()
  assert.match(await field('解决方案').inputValue(), /调整连接池并回归[\s\S]+检查回调重试/)
  assert.doesNotMatch(await field('解决方案').inputValue(), /hidden-private/)
  await btn('取消').click()
  await p.getByText('订单回调异常').click()
  assert.equal(await field('解决方案').inputValue(), '调整连接池并回归')
  await btn('取消').click()
  await btn('转为待办').click()
  await p.getByLabel('验证待办未完成').check()
  await checkWidths('records')
  await btn('日志检索').click()
  await field('日志环境').selectOption('PROD')
  assert.equal(await p.locator('.event').count(), 0)
  await btn('查询日志').click()
  await btn('查看链路').waitFor()
  assert.equal(logCalls.at(-1).stage, 'PROD')
  await p.waitForTimeout(500)
  assert.equal(savedWorkspaces.at(-1).data.incidents[0].trace, 'tr-1024')
  assert.doesNotMatch(JSON.stringify(savedWorkspaces), /demo-private|SocketTimeoutException/)
  await btn('排查记录 (1)').click()
  await btn('存入知识库').click()
  await field('资料正文').waitFor()
  assert.equal(await field('资料标题').inputValue(), '订单回调异常')
  assert.doesNotMatch(await field('资料正文').inputValue(), /tr-1024/)
  await btn('预览').click()
  await p.locator('.paper h2').first().waitFor()
  await checkWidths('article-editor')
  await btn('保存资料').click()
  await btn('新建片段').click()
  await field('资料标题').fill('订单状态查询')
  await field('资料标签').fill('MySQL 订单')
  await field('资料正文').fill(
    'SELECT id, status, updated_at\nFROM orders\nWHERE id = ?;\n-- token=local-example',
  )
  await btn('保存资料').click()
  await p.locator('.reader .hljs-keyword').first().waitFor()
  await btn('收藏资料').click()
  await btn('新建文档').click()
  await field('资料标题').fill('私有文档')
  await field('资料正文').fill('不应附加的内容')
  await btn('保存资料').click()
  await field('搜索知识库').fill('orders')
  await p.locator('.reader .hljs-keyword').first().waitFor()
  await checkWidths('knowledge')
  await shot('Knowledge')
  await btn('知识库问答').click()
  await p.getByLabel('要解决的问题').fill('如何排查回调？')
  await field('检索引用资料').fill('回调')
  await p.getByRole('checkbox', { name: '订单回调异常' }).check()
  const before = sent.length
  await btn('核对引用内容').click()
  await context.waitFor()
  assert.equal(sent.length, before)
  assert.match(await context.inputValue(), /\[1\] 订单状态查询/)
  assert.match(await context.inputValue(), /\[2\] 订单回调异常/)
  await btn('预览发送内容').click()
  await btn('确认发送').click()
  await btn('追问').waitFor()
  assert.doesNotMatch(sent.at(-1).context, /不应附加|tr-1024|local-example/)
  assert.match(sent.at(-1).context, /调整连接池/)
  await btn('关闭').click()
  await btn('发布管理').click()
  await btn('新建计划').click()
  await field('计划名称').fill('订单与网关联合发布')
  await p.getByLabel('发布环境').selectOption('PROD')
  await btn('添加项目').click()
  for (const i of [0, 1]) {
    await field('当前版本').nth(i).fill('v1.0')
    await field('目标版本').nth(i).fill('release/v1.1')
  }
  await field('构建号').first().fill('247')
  await field('回滚方案').fill('恢复原镜像并验证订单回调')
  await checkWidths('release-editor')
  await btn('保存计划').click()
  await btn('核对版本与构建').click()
  await p.getByText(/Jenkins #247 · 成功/).waitFor()
  await p
    .getByText(/GitLab 差异/)
    .first()
    .click()
  await p.getByText('修改 · src/Order.java').first().waitFor()
  assert.ok(await btn('记录开始').first().isDisabled())
  for (const check of await p.locator('.releases input[type=checkbox]').all()) await check.check()
  await checkWidths('release')
  await shot('Release')
  await btn('记录开始').first().click()
  await btn('确认记录').click()
  await p.getByText(/关联构建尚未核实成功/).waitFor()
  await btn('确认记录').click()
  await btn('记录成功').click()
  await btn('确认记录').click()
  assert.equal(verifyCount, 3)
  await btn('记录回滚').click()
  await field('操作说明').fill('回调异常，已恢复旧镜像')
  await btn('确认记录').click()
  await p.getByText('回调异常，已恢复旧镜像').waitFor()
  await btn('AI 发布分析').click()
  assert.match(await context.inputValue(), /修复网关超时重试/)
  assert.match(await context.inputValue(), /已回滚/)
  await btn('预览发送内容').click()
  await btn('确认发送').click()
  await btn('编辑回答').click()
  await field('编辑回答').fill('回归验证：检查网关重试次数')
  await btn('写入发布说明').click()
  await btn('保存说明').click()
  await p.getByText('回归验证：检查网关重试次数').waitFor()
  await p.waitForTimeout(500)
  const release = savedWorkspaces.at(-1).data.releases[0]
  assert.equal(release.history.length, 3)
  assert.equal(release.targets.length, 2)
  assert.doesNotMatch(JSON.stringify(release), /Order.java|81fe260/)
  await btn('应用导航').click()
  await shot('Apps')
  await btn('添加应用').click()
  await btn('分组').click()
  await p.getByRole('combobox',{name:'搜索分组'}).waitFor()
  await shot('AppGroupEditor')
  await p.getByRole('combobox',{name:'搜索分组'}).fill('外部服务')
  await btn('新建分组「外部服务」').click()
  assert.equal(await btn('分组').innerText(),'外部服务')
  await btn('取消').click()
  const groups=p.getByLabel('应用分组',{exact:true})
  if(await p.evaluate(()=>CSS.supports('appearance','base-select'))){
    await groups.click()
    await p.waitForSelector('select:open')
    await shot('GroupPicker')
    await p.keyboard.press('Escape')
  }
  await groups.selectOption({index:1})
  assert.equal(await p.locator('.group-picker span').innerText(),await groups.inputValue())
  await groups.selectOption('')
  await btn('列表视图').click()
  await checkWidths('list')
  await btn('切换主题').click()
  for (const name of ['时间戳转换', 'SQL 格式化', 'JSON 格式化'])
    await p.locator('nav').getByTitle(name).click()
  const input = p.getByRole('textbox', { name: '输入', exact: true })
  await input.click()
  await p.keyboard.insertText(
    JSON.stringify({
      code: 200,
      message: '查询成功',
      data: {
        service: 'order-service',
        environment: 'TEST',
        route: '/api/orders',
        status: 'UP',
        instances: [
          { id: 'order-01', latencyMs: 38 },
          { id: 'order-02', latencyMs: 42 },
        ],
      },
    }),
  )
  await input.press('Control+Enter')
  await p.locator('[aria-label="输出"] .cm-line').nth(10).waitFor()
  assert.ok(await btn('复制结果').isEnabled())
  await p.waitForTimeout(400)
  await shot('Tools')
  await checkWidths('tools')
  alerts.unshift({id:'d2-message',kind:'diagnostic',title:'构建诊断已完成',detail:'API 网关 · #240',target:'d2',project:'p0',at:+time,unread:true,archived:false})
  await btn('打开消息中心').click()
  await p.getByText('构建诊断已完成',{exact:true}).click()
  await p.getByText(/esb\/api-gateway #240 .*自动生成/).waitFor()
  assert.equal(alerts[0].unread,false)
  await btn('日志中心').click()
  await btn('查询日志').click()
  await btn('SkyWalking 诊断').click()
  await btn('查询链路').waitFor()
  assert.equal(await field('Trace ID').inputValue(),'tr-1024')
  await btn('查询链路').click()
  await btn('查看节点 1').waitFor()
  await btn('日志中心').click()
  await btn('查询日志').click()
  await btn('智能排查').click()
  assert.equal(await field('排查 Trace ID').inputValue(),'tr-1024')
  await btn('开始排查').click()
  const investigation = p.locator('.investigation')
  await investigation.getByRole('heading',{name:'综合排查报告'}).waitFor()
  assert.equal(logCalls.at(-1).keyword,'tr-1024')
  assert.match(await investigation.innerText(),/Loki · 匹配 2 条/)
  assert.doesNotMatch(await investigation.innerText(),/demo-private|tr-10245/)
  await checkWidths('investigation')
  await shot('Investigation')
  await p.setViewportSize({width:390,height:844})
  await shot('InvestigationMobile')
  await p.setViewportSize({width:1440,height:960})
  const download=p.waitForEvent('download')
  await btn('导出 Markdown').click()
  assert.match((await download).suggestedFilename(),/DevDeck-investigation-\d+\.md/)
  await btn('查看链路报告').click()
  await p.getByRole('heading',{name:'tr-1024'}).waitFor()
  await btn('智能排查').click()
  await btn('故障描述').click()
  await field('排查故障描述').fill('订单回调超时')
  await btn('开始排查').click()
  await investigation.getByRole('heading',{name:'综合排查报告'}).waitFor()
  assert.equal(logCalls.at(-1).keyword,'')
  assert.match(await investigation.innerText(),/tr-1024/)
  await btn('存入知识库').click()
  assert.match(await field('资料正文').inputValue(),/SQLTimeoutException/)
  assert.doesNotMatch(await field('资料正文').inputValue(),/demo-private/)
  await btn('取消').click()
  assert.deepEqual(errors, [])
  console.log('Dashboard, drawer, build links and responsive layouts passed')
} finally {
  await browser.close()
  await server.close()
}
