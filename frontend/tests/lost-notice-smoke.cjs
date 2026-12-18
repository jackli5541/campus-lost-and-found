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
const category = { id: 3, label: '雨伞水杯' }
const area = { id: 2, label: '图书馆', latitude: 27.9, longitude: 120.7 }
const report = { id: 'report-1', version: '1', status: 'OPEN', category, area, lostStartAt: null, lostEndAt: null,
  publicTags: ['黑色', '折叠式'], updatedAt: '2026-12-17T08:30:00+08:00' }
const notice = { id: 'notice-1', title: '寻找黑色折叠伞', description: '图书馆附近遗失，请提供线索。',
  photoUrl: 'data:image/svg+xml,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" width="200" height="120"><rect width="200" height="120" fill="black"/></svg>'),
  category, area, latitude: 27.9243, longitude: 120.7046, lostFromDate: '2026-12-16', lostToDate: '2026-12-16', publicTags: report.publicTags,
  publisher: { id: 'owner', nickname: '失主同学' }, publishedAt: '2026-12-17T08:30:00+08:00' }
let ownerNotice = null
const writes = []
const reports = new Map()
const newNotices = new Map()
let rejectNextPublication = false
const queries = []
const contacts = []

async function mock(page, userId) {
  await require('./amap-fixture.cjs').mockAmap(page)
  await page.route('**/api/v1/**', async route => {
    const req = route.request()
    const url = new URL(req.url())
    const endpoint = url.pathname
    let data = []
    if (endpoint === '/api/v1/me') data = { profile: { id: userId, nickname: userId === 'owner' ? '失主同学' : '热心同学',
      email: 'test@example.com', avatarUrl: null }, csrfToken: 'fixture', expiresAt: new Date(Date.now() + 3600000).toISOString() }
    else if (endpoint === '/api/v1/catalog/categories') data = [category]
    else if (endpoint === '/api/v1/catalog/areas') data = [area]
    else if (endpoint === '/api/v1/items') data = { items: [
      { id:'found-1', name:'测试拾获物', description:'拾获说明', status:'OPEN', categoryId:3, latitude:27.926, longitude:120.705, publishedAt:notice.publishedAt },
      { id:'found-2', name:'同地拾获雨伞', description:'同一地点拾获说明', status:'OPEN', categoryId:3, latitude:notice.latitude, longitude:notice.longitude, publishedAt:notice.publishedAt },
      { id:'claimed-1', name:'已认领测试物品', status:'CLAIMED', latitude:27.925, longitude:120.706 },
      { id:'legacy-1', name:'旧版无坐标物品', status:'OPEN', area },
    ], nextCursor:null }
    else if (endpoint === '/api/v1/map/points') {
      for (const key of ['south', 'north', 'west', 'east']) assert.ok(url.searchParams.has(key), 'viewport required')
      const all = [
        { id:'found-1', type:'found', title:'测试拾获物', text:'拾获说明', categoryId:3, latitude:27.926, longitude:120.705, publishedAt:notice.publishedAt, href:'/items/found-1' },
        { id:'found-2', type:'found', title:'同地拾获雨伞', text:'同一地点拾获说明', categoryId:3, latitude:notice.latitude, longitude:notice.longitude, publishedAt:notice.publishedAt, href:'/items/found-2' },
        { ...notice, type:'lost', image:notice.photoUrl, text:notice.description, categoryId:3, area:area.label, publisher:notice.publisher.nickname, tags:notice.publicTags, href:'/notices/notice-1' },
      ]
      for (const [reportId, entry] of newNotices) {
        const source = reports.get(reportId).report
        all.push({ ...entry, type: 'lost', text: entry.description, latitude: source.latitude, longitude: source.longitude,
          href: '/notices/' + entry.id })
      }
      const q = url.searchParams.get('q')
      const type = url.searchParams.get('type')
      if (type === 'found') await new Promise(resolve => setTimeout(resolve, 600))
      data = { points: all.filter(p => (!type || type === 'all' || type === p.type) && (!q || (p.title + p.text).includes(q))), truncated:false }
    }
    else if (endpoint === '/api/v1/items/found-1') data = { id:'found-1', name:'测试拾获物', description:'拾获说明', status:'OPEN', category, area, publicTags:['蓝色'], pickupPlace:'图书馆服务台', foundStartAt:null, publishedAt:notice.publishedAt }
    else if (endpoint === '/api/v1/items/found-2') data = { id:'found-2', name:'同地拾获雨伞', description:'同一地点拾获说明', status:'OPEN', category, area, publicTags:[], pickupPlace:'服务台', publishedAt:notice.publishedAt }
    else if (endpoint === '/api/v1/notices') {
      queries.push(url.searchParams)
      if (url.searchParams.get('q')) await new Promise(resolve => setTimeout(resolve, 600))
      data = { items: [notice], nextCursor: null }
    }
    else if (endpoint === '/api/v1/notices/notice-1') data = notice
    else if (endpoint === '/api/v1/me/conversations' && req.method() === 'POST') {
      contacts.push(req.postDataJSON()); data = { id: 'conversation-1' }
    } else if (endpoint === '/api/v1/me/conversations/conversation-1/messages') data = { items: [], nextCursor: null,
      latestCursor: null, peer: { id: 'owner', nickname: '失主同学', avatarUrl: null } }
    else if (endpoint === '/api/v1/me/reports' && req.method() === 'POST') {
      const id = 'new-' + (reports.size + 1)
      const { latitude, longitude, publicTags, privateProof } = req.postDataJSON()
      reports.set(id, { report: { ...report, id, latitude, longitude, publicTags }, privateProof, photoUrl: null })
      data = { id, version: '1', status: 'OPEN' }
    }
    else if (/^\/api\/v1\/me\/reports\/new-\d+(?:\/notice)?$/.test(endpoint)) {
      const id = endpoint.split('/')[5]
      if (!endpoint.endsWith('/notice')) data = reports.get(id)
      else {
        if (req.method() === 'PUT') {
          if (rejectNextPublication) {
            rejectNextPublication = false
            return route.fulfill({ status: 503, json: { error: { code: 'UNAVAILABLE', message: '启事暂不可用' } } })
          }
          newNotices.set(id, { id: 'notice-' + id, ...req.postDataJSON(), active: true, visible: true,
            publishedAt: notice.publishedAt, updatedAt: notice.publishedAt })
        }
        data = { notice: newNotices.get(id) ?? null }
      }
    }
    else if (endpoint === '/api/v1/me/reports/report-1') data = { report, privateProof: '绝不公开的核验线索', photoUrl: null }
    else if (endpoint === '/api/v1/me/reports/report-1/notice') {
      if (req.method() === 'PUT') {
        writes.push(req.postDataJSON())
        ownerNotice = { id: notice.id, ...req.postDataJSON(), active: true, visible: true,
          publishedAt: notice.publishedAt, updatedAt: notice.publishedAt }
      } else if (req.method() === 'DELETE') {
        writes.push('withdraw'); ownerNotice = { ...ownerNotice, active: false, visible: false }
      }
      data = { notice: ownerNotice }
    } else if (endpoint.endsWith('/candidates')) data = { items: [], nextCursor: null }
    await route.fulfill({ json: { data } })
  })
}

;(async () => {
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve))
  const browser = await chromium.launch({ headless: true })
  const base = 'http://127.0.0.1:' + server.address().port
  try {
    const visitor = await browser.newPage({ viewport: { width: 390, height: 844 } })
    await mock(visitor, 'helper')
    await visitor.goto(base + '/notices')
    await visitor.getByRole('link', { name: /寻找黑色折叠伞/ }).waitFor()
    await visitor.locator('.notice-tile-photo .q-img__image--loaded').waitFor()
    await visitor.getByRole('textbox', { name: '搜索寻物启事' }).fill('黑色')
    await visitor.getByLabel('物品分类').selectOption('3')
    await visitor.getByLabel('校园区域').selectOption('2')
    const noticeResponse = visitor.waitForResponse(response => new URL(response.url()).searchParams.get('q') === '黑色')
    const noticeCard = await visitor.locator('.notice-tile').elementHandle()
    await visitor.getByRole('button', { name: '搜索', exact: true }).click()
    await visitor.locator('.notice-grid[aria-busy="true"]').waitFor()
    assert.equal(await noticeCard.evaluate(el => el.isConnected), true, 'notice list must remain mounted during filtering')
    await noticeResponse
    await visitor.locator('.notice-grid[aria-busy="false"]').waitFor()
    assert.ok(queries.some(q => q.get('q') === '黑色' && q.get('categoryId') === '3' && q.get('areaId') === '2'))
    await visitor.getByRole('link', { name: /寻找黑色折叠伞/ }).click()
    await visitor.getByRole('heading', { name: '寻找黑色折叠伞' }).waitFor()
    await visitor.locator('.notice-detail-photo .q-img__image--loaded').waitFor()
    assert.equal(await visitor.getByText('绝不公开的核验线索').count(), 0)
    await visitor.getByRole('button', { name: '提供线索' }).click()
    await visitor.waitForURL('**/me/conversations/conversation-1')
    assert.deepEqual(contacts, [{ peerUserId: 'owner' }])
    await visitor.getByText('从这条寻物启事进入').waitFor()

    await visitor.goto(base + '/map')
    await visitor.getByRole('heading', { name: '校园失物招领地图' }).waitFor()
    await visitor.locator('.q-item').filter({ hasText: '测试拾获物' }).waitFor()
    await visitor.locator('.q-item').filter({ hasText: notice.title }).waitFor()
    assert.equal(await visitor.getByText('已认领测试物品').count(), 0)
    assert.equal(await visitor.getByText('旧版无坐标物品').count(), 0)
    await visitor.getByRole('button', { name: '定位当前位置', exact: true }).click()
    await visitor.getByText('附近物品', { exact:true }).waitFor()
    await visitor.getByText(/约 \d+ 米/).first().waitFor()
    await visitor.getByRole('button', { name: '测试拾获物', exact:true }).click()
    const details = visitor.getByRole('dialog')
    await details.getByRole('heading', { name:'测试拾获物' }).waitFor()
    await details.getByText('图书馆服务台').waitFor()
    await details.getByRole('button', { name:'关闭标点详情' }).click()
    await details.waitFor({ state: 'hidden' })
    await visitor.getByRole('button', { name: '该位置有 2 条失物招领信息' }).click()
    await details.getByText('该位置有 2 条信息').waitFor()
    await details.getByText(notice.title, { exact: true }).click()
    await details.getByRole('heading', { name: notice.title }).waitFor()
    await details.getByRole('button', { name:'关闭标点详情' }).click()
    await details.waitFor({ state: 'hidden' })
    await visitor.getByRole('textbox', { name: '搜索物品、特征或区域' }).fill('黑色')
    await visitor.locator('.q-item').filter({ hasText: '测试拾获物' }).waitFor({ state:'hidden' })
    await visitor.getByRole('textbox', { name: '搜索物品、特征或区域' }).clear()
    await visitor.getByRole('button', { name: '遗失', exact: true }).click()
    await visitor.locator('.q-item').filter({ hasText: '测试拾获物' }).waitFor({ state:'hidden' })
    await visitor.locator('.map-wrap[aria-busy="false"]').waitFor()
    await visitor.getByRole('button', { name: '拾获', exact: true }).click()
    await visitor.locator('.map-wrap[aria-busy="true"]').waitFor()
    assert.ok(await visitor.locator('.map-results').getByText(notice.title).isVisible(), 'keep current map results during a type change')
    await visitor.locator('.map-wrap[aria-busy="false"]').waitFor()
    await visitor.locator('.map-results').getByText('测试拾获物', { exact: true }).waitFor()
    await visitor.getByRole('button', { name: '遗失', exact: true }).click()
    await visitor.locator('.map-wrap[aria-busy="false"]').waitFor()
    await visitor.getByRole('button', { name:notice.title, exact:true }).click()
    await details.getByRole('heading', { name: notice.title }).waitFor()
    await details.getByText('黑色', { exact: true }).waitFor()
    await details.getByRole('link', { name: '查看详情' }).waitFor()
    const owner = await browser.newPage({ viewport: { width: 390, height: 844 } })
    await mock(owner, 'owner')
    for (const [route, label] of [['/items/new', '拾获位置地图'], ['/me/reports/new', '遗失位置地图']]) {
      await owner.goto(base + route)
      await owner.getByLabel(label).waitFor()
      await owner.evaluate(() => { window.mockLocationFailure = true })
      await owner.getByRole('button', { name: '定位当前位置' }).click()
      await owner.getByText(/无法获取当前位置/).waitFor()
      await owner.evaluate(() => { window.mockLocationFailure = false })
      await owner.getByRole('button', { name: '定位当前位置' }).click()
      await owner.getByText(/27.92510, 120.70480/).waitFor()
      await owner.getByText(/估计精度约 23 米/).waitFor()
      await owner.getByLabel(label).click({ position: { x: 20, y: 150 } })
      await owner.getByText(/27.90123, 120.70456/).waitFor()
    }
    await owner.goto(base + '/me/reports/report-1?notice=1')
    await owner.getByLabel('公开标题', { exact: true }).fill(notice.title)
    await owner.getByLabel('公开说明', { exact: true }).fill(notice.description)
    assert.equal(writes.length, 0, 'Viewing owner draft must not publish')
    await owner.getByRole('button', { name: '确认公开发布' }).click()
    await owner.getByRole('link', { name: '查看公开启事' }).waitFor()
    assert.deepEqual(writes[0], { title: notice.title, description: notice.description })
    await owner.getByRole('button', { name: '撤下启事' }).click()
    await owner.getByText('已撤下', { exact: true }).waitFor()
    assert.deepEqual(writes, [{ title: notice.title, description: notice.description }, 'withdraw'])
    assert.equal(await owner.getByRole('link', { name: '查看公开启事' }).count(), 0)
    async function submitReport(path, feature, isPublic) {
      await owner.goto(base + path)
      const publicly = owner.getByRole('checkbox', { name: '同时公开寻物启事' })
      assert.equal(await publicly.isChecked(), true)
      if (!isPublic) await publicly.uncheck()
      await owner.getByRole('combobox', { name: '物品类别' }).selectOption('3')
      await owner.getByLabel('遗失位置地图').click({ position: { x: 20, y: 150 } })
      await owner.locator('textarea[name=tags]').fill(feature)
      await owner.locator('textarea[name=proof]').fill('只用于核验的暗记')
      await owner.getByRole('button', { name: isPublic ? '保存并公开' : '保存登记', exact: true }).click()
    }

    await submitReport('/me/reports/new', '测试蓝色', true)
    await owner.waitForURL('**/me/reports/new-1')
    await owner.getByText('已公开', { exact: true }).waitFor()
    assert.equal(newNotices.get('new-1').title, '寻找测试蓝色的雨伞水杯')
    assert.ok(!JSON.stringify(newNotices.get('new-1')).includes('只用于核验'))
    await visitor.goto(base + '/map')
    await visitor.getByRole('button', { name: '遗失', exact: true }).click()
    await visitor.locator('.map-results').getByText('寻找测试蓝色的雨伞水杯', { exact: true }).waitFor()

    await submitReport('/me/reports/new?notice=1', '测试私有', false)
    await owner.waitForURL('**/me/reports/new-2')
    await owner.getByText('未公开', { exact: true }).waitFor()
    assert.equal(newNotices.has('new-2'), false)

    rejectNextPublication = true
    await submitReport('/me/reports/new?notice=1', '测试失败恢复', true)
    await owner.waitForURL('**/me/reports/new-3?notice=1&publication=unconfirmed')
    await owner.getByText(/暂未确认启事是否公开/).waitFor()
    await owner.getByRole('button', { name: '确认公开发布', exact: true }).click()
    await owner.getByText('已公开', { exact: true }).waitFor()
    assert.equal(reports.size, 3, 'retrying the notice must not create another report')
    console.log('PASS: map and notice lifecycle, default publication, private opt-out and recovery')
  } finally { await browser.close(); server.close() }
})().catch(error => { console.error(error); server.close(); process.exit(1) })
