// Run after npm run build, with Playwright installed or PLAYWRIGHT_MODULE set.
const assert = require('node:assert/strict')
const http = require('node:http')
const fs = require('node:fs')
const path = require('node:path')
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')

const dist = path.resolve(__dirname, '../dist')
const types = { '.js': 'text/javascript', '.css': 'text/css', '.html': 'text/html', '.woff2': 'font/woff2' }
const server = http.createServer((req, res) => {
  const target = path.resolve(dist, '.' + new URL(req.url, 'http://localhost').pathname)
  const file = target.startsWith(dist + path.sep) && fs.existsSync(target) && fs.statSync(target).isFile()
    ? target : path.join(dist, 'index.html')
  res.setHeader('Content-Type', types[path.extname(file)] || 'application/octet-stream')
  fs.createReadStream(file).pipe(res)
})

;(async () => {
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve))
  const browser = await chromium.launch({ headless: true })
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } })
    const writes = []
    const item = {
      id: '12345678-1234-1234-1234-123456789abc', name: '蓝色笔记本', description: '蓝色封皮',
      publicDescription: '蓝色封皮', coverUrl: '', status: 'OPEN', area: { id: 2, label: '图书馆' },
    }
    await page.route('**/api/v1/**', async route => {
      const request = route.request()
      const endpoint = new URL(request.url()).pathname
      if (endpoint === '/api/v1/assistant/chat/stream') {
        const events = [
          { type: 'tools', names: ['search_items', 'prepare_lost_report'] },
          { type: 'done', reply: { answer: '找到一条候选记录，请核对登记草稿。', results: [
            { type: 'search', data: { items: [item], nextCursor: null } },
            { type: 'report', data: { categoryId: 4, areaId: 2, publicTags: ['蓝色'] } },
          ] } },
        ]
        return route.fulfill({ contentType: 'application/x-ndjson', body: events.map(event => JSON.stringify(event)).join('\n') + '\n' })
      }
      let data = []
      if (endpoint === '/api/v1/me') data = { profile: { id: 'test', nickname: '测试', email: 'test@example.com', avatarUrl: null },
        csrfToken: 'fixture', expiresAt: new Date(Date.now() + 3600000).toISOString() }
      else if (endpoint === '/api/v1/items') data = { items: [], nextCursor: null }
      else if (endpoint === '/api/v1/catalog/categories') data = [{ id: 4, label: '书籍' }]
      else if (endpoint === '/api/v1/catalog/areas') data = [{ id: 2, label: '图书馆', latitude: 27.9, longitude: 120.7 }]
      else if (endpoint === '/api/v1/me/reports' && request.method() === 'POST') {
        writes.push({ body: request.postDataJSON(), key: request.headers()['idempotency-key'] })
        data = { id: 'report-1', version: '1', status: 'OPEN' }
      } else if (endpoint.endsWith('/candidates')) data = { items: [], nextCursor: null }
      await route.fulfill({ json: { data } })
    })
    await page.goto('http://127.0.0.1:' + server.address().port + '/items')
    await page.locator('nav .assistant-nav').click()
    await page.getByRole('textbox', { name: '聊天消息' }).fill('找一下蓝色笔记本并登记寻物')
    await page.getByRole('checkbox', { name: /同意将本次材料/ }).check()
    await page.getByRole('button', { name: '发送', exact: true }).click()
    await page.getByRole('link', { name: /蓝色笔记本/ }).waitFor()
    const confirmation = page.getByRole('button', { name: '确认登记', exact: true })
    await confirmation.waitFor()
    assert.equal(writes.length, 0, 'Draft must never perform a write')
    await page.getByLabel('公开特征（逗号分隔）').fill('蓝色，横线')
    await page.getByLabel('私密核验线索（可选，仅本次提交）').fill('首页有我自己写下的特殊标记')
    await confirmation.click()
    await page.getByText('寻物登记成功').waitFor()
    assert.equal(writes.length, 1)
    assert.ok(writes[0].key, 'Idempotency key missing')
    assert.deepEqual(writes[0].body.publicTags, ['蓝色', '横线'])
    assert.equal(writes[0].body.categoryId, 4)
    assert.equal(writes[0].body.areaId, 2)
    assert.equal(writes[0].body.privateProof, '首页有我自己写下的特殊标记')
    assert.equal(await confirmation.count(), 0)
    console.log('PASS: mobile search card, editable draft, no write before confirmation, one idempotent submission, receipt')
  } finally {
    await browser.close()
    server.close()
  }
})().catch(error => { console.error(error); server.close(); process.exit(1) })
