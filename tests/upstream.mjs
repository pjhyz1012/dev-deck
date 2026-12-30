// Deterministic upstream simulation for the isolated Compose browser test.
import { createServer } from 'node:http'
createServer(async (req, res) => {
  const url = new URL(req.url, 'http://fixture')
  const path = url.pathname
  function json(data, status = 200) {
    res.writeHead(status, { 'Content-Type': 'application/json' })
    res.end(JSON.stringify(data))
  }
  if (path === '/graphql' && req.method === 'POST') {
    let body = ''
    for await (const chunk of req) body += chunk
    const { query, variables } = JSON.parse(body)
    if (req.headers.authorization !== 'Bearer oap-test' || req.headers.cookie || /mutation/.test(query)) return json({},403)
    if (query.includes('queryLogs(condition:')) {
      const c=variables.condition
      if(c.serviceId!=='Z2F0ZXdheQ==.1'||c.paging.pageSize!==60)return json({},403)
      const traceId=c.relatedTrace.traceId
      return json({data:{queryLogs:{logs:[{
        traceId,serviceName:'gateway',serviceInstanceName:'node-a',timestamp:Date.now(),
        content:'java.net.SocketTimeoutException: private-log',tags:[{key:'level',value:'ERROR'}]
      }]}}})
    }
    if (query.includes('readMetricsValues')) {
      if (variables.traffic.entity.serviceName!=='gateway'||variables.traffic.entity.endpointName!=='GET:/orders/{id}'||
          variables.current.start!=='2026-11-18 0946'||variables.baseline.start!=='2026-11-11 0946')return json({},400)
      const data={}
      for (const period of ['current','baseline']) {
        const today=period==='current'
        const series=value=>({values:{values:Array.from({length:15},(_,i)=>({
          id:(today?'20261118':'20261111')+(i===14?'1000':'09'+(46+i)),value,isEmptyValue:false
        }))}})
        data[period+'Traffic']=series(120)
        data[period+'Success']=series(today?9600:9990)
        data[period+'Latency']=[{label:'95',...series(today?748:173)},{label:'99',...series(today?860:212)}]
      }
      return json({data})
    }
    if (!query.includes('queryTrace(traceId: $traceId)') || /tags|logs/.test(query)) return json({},403)
    const traceId = variables.traceId
    if (traceId === 'devdeck-probe-00000000') return json({data:{queryTrace:null}})
    if (traceId==='metric-case')return json({data:{queryTrace:{spans:[
      {traceId,segmentId:'test',spanId:0,parentSpanId:-1,serviceCode:'gateway',serviceInstanceName:'node-a',
       startTime:1794996000000,endTime:1794996000800,endpointName:'GET:/orders/{id}',type:'Entry',layer:'Http',isError:true}
    ]}}})
    if (traceId !== 'devdeck.trace.1') return json({errors:[{message:'sensitive failure'}]})
    const base = {traceId,segmentId:'seg',parentSpanId:-1,spanId:0,startTime:Date.now()-500,endTime:Date.now(),serviceInstanceName:"node-a",
      serviceCode:'gateway',type:'Entry',layer:'Http',isError:true,endpointName:'POST:/api/orders/123?token=private-demo'}
    return json({data:{queryTrace:{spans:[base,{...base,spanId:1,parentSpanId:0,type:'Exit',
      startTime:1700000000005,endTime:1700000000350,endpointName:'POST:/hidden',serviceCode:'excluded-service'}]}}})
  }
  if (path==='/whoAmI/api/json') return json({authenticated:req.headers.authorization==='Basic '+Buffer.from('fixture:fixture').toString('base64')})
  if (path==='/api/json') return json({jobs:[
    {name:'team',_class:'com.cloudbees.hudson.plugins.folder.Folder'},
    {name:'pack',_class:'hudson.model.FreeStyleProject',buildable:true,color:'blue'}]})
  if (path==='/job/team/api/json') return json({jobs:[{name:'sample',_class:'org.jenkinsci.plugins.workflow.job.WorkflowJob',buildable:true}]})
  if (path==='/job/pack/api/json')return json({fullName:'pack',_class:'hudson.model.FreeStyleProject',buildable:true,property:[]})
  if (path==='/job/team/job/sample/api/json' && url.searchParams.get('tree')?.startsWith('fullName,'))return json({
    _class:'org.jenkinsci.plugins.workflow.job.WorkflowJob',fullName:'team/sample',buildable:true,
    property:[{parameterDefinitions:[
      {name:'BRANCH',_class:'hudson.model.StringParameterDefinition',defaultParameterValue:{value:'main'}},
      {name:'ENV',_class:'hudson.model.ChoiceParameterDefinition',choices:['dev','test']},
      {name:'CHECK',_class:'hudson.model.BooleanParameterDefinition',defaultParameterValue:{value:false}},
    ]}]
  })
  if(req.method==='POST' && ['/job/team/job/sample/buildWithParameters','/job/pack/build'].includes(path)){
    let data=''
    for await (const chunk of req) data+=chunk
    const simple=path==='/job/pack/build'
    const form=new URLSearchParams(data)
    if(req.headers.authorization!=='Basic '+Buffer.from('fixture:fixture').toString('base64')
       || req.headers.cookie || !req.headers['content-type'].startsWith('application/x-www-form-urlencoded')
       || (simple ? data!=='' : form.get('BRANCH')!=='feature/a+b &测试'||form.get('ENV')!=='test'||form.get('CHECK')!=='true'))
      return json({},400)
    res.writeHead(201,{Location:'/queue/item/'+(simple?12:11)+'/'})
    return res.end()
  }
  if(path==='/queue/item/11/api/json')return json({id:11,executable:{number:8}})
  if(path==='/queue/item/12/api/json')return json({id:12,cancelled:true})
  if(path==='/job/team/job/sample/8/api/json')return json({number:8,queueId:11,result:'SUCCESS',building:false})
  if(path==='/job/team/job/sample/8/logText/progressiveText'){
    res.writeHead(200,{'X-Text-Size':'12','X-More-Data':'false'})
    return res.end('build passed')
  }
  if (path === '/orders/v1/42' || path === '/orders-live/v1/42') {
    if (req.headers.cookie || req.headers['x-csrf-token']) return json({}, 400)
    if (req.method === 'GET')
      return json({ state: path.startsWith('/orders-live') ? 'LIVE' : 'TEST', id: 42 })
    if (req.method === 'POST' && path === '/orders/v1/42') {
      let body = ''
      for await (const chunk of req) body += chunk
      return json({ ok: JSON.parse(body).message === '你好' }, 201)
    }
  }
  if (path === '/orders/actuator/health') return json({ status: 'UP' })
  if (path === '/orders/actuator/info')
    return json({ build: { version: '1.2.3' }, git: { commit: { id: 'a1b2c3d' } } })
  if (path === '/orders-live/health')
    return json({ status: 'DOWN', version: '1.2.2', commit: 'bbcc123' })
  if (
    path === '/api/v4/projects/42/repository/compare' &&
    req.method === 'GET' &&
    url.searchParams.get('straight') === 'true' &&
    url.searchParams.get('from') === 'v1' &&
    url.searchParams.get('to') === 'release/v2'
  ) {
    return json({
      commits: [{ short_id: 'abc123', title: 'release fixture' }],
      diffs: [{ new_path: 'fixture.sql', new_file: true }],
    })
  }
  const reviewSha = 'abc123' + 'b'.repeat(34)
  if (path === '/api/v4/projects/42/repository/commits/abc123')
    return json({id:reviewSha,title:'fix workflow',author_name:'test'})
  if (path === '/api/v4/projects/42/merge_requests/11')
    return json({iid:11,sha:reviewSha,title:'review workspace',author:{name:'test'},head_pipeline:{sha:reviewSha,status:'success'}})
  if (path === '/job/team/job/sample/6/api/json' && req.method === 'GET')
    return json({ number: 6, result: 'SUCCESS', building: false, timestamp: 1700000000000 })
  if (
    [
      '/api/v4/projects/42/repository/commits/abc123/diff',
      '/api/v4/projects/42/repository/commits/'+reviewSha+'/diff',
      '/api/v4/projects/42/merge_requests/11/diffs',
    ].includes(path)
  ) {
    return json([
      {
        new_path: 'schema.sql',
        new_file: true,
        diff: '@@ -0,0 +1,2 @@\n+fixture-secret-line\n+ALTER TABLE sample DROP COLUMN fixture_private;',
      },
    ])
  }
  if (path === '/api/v4/projects/42/repository/commits') {
    return json([
      { short_id: 'abc123', title: 'fix workflow', author_name: 'test', committed_date: '2026-01-01' },
    ])
  }
  if (path === '/api/v4/projects/42/merge_requests') {
    return json([
      {
        iid: 11,
        state: 'opened',
        sha: 'abc123',
        title: 'review workspace',
        author: { name: 'test' },
        updated_at: '2026-01-02',
      },
    ])
  }
  if (path === '/job/team/job/sample/api/json') {
    return json({
      builds: [{ number: 7, result: 'FAILURE', timestamp: 1700000000000, duration: 91000 }],
    })
  }
  if (path === '/job/team/job/sample/7/api/json')
    return json({number:7, result:'FAILURE',building:false,timestamp:1700000000000,duration:91000})
  if (path === '/job/team/job/sample/7/logText/progressiveText') {
    const first = url.searchParams.get('start') === '0'
    res.writeHead(200, { 'X-Text-Size': first ? '6' : '12', 'X-More-Data': String(first) })
    return res.end(first ? '开始' : '结束\n[ERROR] cannot find symbol\npassword=hide-me cannot find symbol')
  }
  if (path === '/v1/chat/completions' && req.method === 'POST') {
    let text = ''
    for await (const chunk of req) text += chunk
    const body = JSON.parse(text)
    if (
      req.headers.authorization !== 'Bearer fixture-key' ||
      body.model !== 'fixture-model' ||
      body.messages[0]?.role !== 'system' ||
      !body.messages[1]?.content.includes('fix workflow') && !['连接测试','核对编译'].includes(body.messages[1]?.content)
    )
      return json({}, 400)
    return json({ choices: [{ message: { role: 'assistant', content: '测试摘要 · 修复工作流' } }] })
  }
  if (path === '/api/diagnoses' && req.method === 'POST') {
    let text = ''
    for await (const chunk of req) text += chunk
    const data = JSON.parse(text)
    if (data.projectKey === 'foo' && data.jobKey === 'bar' && data.buildNumber === 7)
      return json({ taskId: 701, status: 'PENDING' }, 202)
  }
  if (path === '/api/diagnoses/701') {
    return json({
      projectKey: 'foo',
      jobKey: 'bar',
      buildNumber: 7,
      report: '构建失败分析测试报告',
      status: 'SUCCEEDED',
    })
  }
  json({}, 404)
}).listen(8288, process.env.FIXTURE_BIND || '127.0.0.1')
