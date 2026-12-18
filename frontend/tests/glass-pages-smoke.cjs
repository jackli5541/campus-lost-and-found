// Read-only visual regression using local fixtures. Run after npm run build.
const assert = require('node:assert/strict')
const fs = require('node:fs')
const http = require('node:http')
const path = require('node:path')
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')
const { mockAmap } = require('./amap-fixture.cjs')
const dist = path.resolve(__dirname, '../dist')
const types = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.woff2': 'font/woff2', '.woff': 'font/woff', '.png': 'image/png' }
const server = http.createServer((req, res) => {
  const target = path.resolve(dist, '.' + new URL(req.url, 'http://localhost').pathname)
  const file = target.startsWith(dist + path.sep) && fs.existsSync(target) && fs.statSync(target).isFile() ? target : path.join(dist, 'index.html')
  res.setHeader('Content-Type', types[path.extname(file)] || 'application/octet-stream')
  fs.createReadStream(file).pipe(res)
})
const date = '2026-12-17T08:30:00+08:00'
const person = { id: 'test-user', nickname: '测试同学', avatarUrl: null, email: 'test@example.com' }
const peer = { id: 'test-peer', nickname: '校园同学', avatarUrl: null }
const area = { id: 1, label: '图书馆', latitude: 27.9249, longitude: 120.7048 }
const category = { id: 2, label: '文具' }
const cover = 'data:image/svg+xml,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" width="400" height="300"><rect width="400" height="300" fill="#e5edfa"/><rect x="110" y="55" width="180" height="190" rx="18" fill="#456d91"/><path d="M135 82v137m30-108h90m-90 40h90" stroke="#fff" stroke-width="6"/></svg>')
const item = { id: 'found', version: '1', name: '测试笔记本', description: '蓝色封皮，带有标记。', publicDescription: '蓝色封皮，带有标记。', coverUrl: cover, publishedAt: date, publisher: peer, status: 'OPEN', isClaimed: false, area, category, categoryId: category.id, latitude: area.latitude, longitude: area.longitude, publicTags: ['蓝色'], pickupPlace: '图书馆服务台', contactLabel: '站内联系', foundStartAt: date, foundEndAt: date, coverMediaId: 'cover', actions: ['EDIT', 'MARK_CLAIMED', 'REMOVE'] }
const report = { id: 'report', version: '1', status: 'OPEN', category, area, latitude: area.latitude, longitude: area.longitude, lostStartAt: date, lostEndAt: date, publicTags: ['蓝色'], updatedAt: date }
const notice = { id: 'notice', title: '寻找测试笔记本', description: '寻找蓝色封皮的笔记本。', category, area, latitude: area.latitude, longitude: area.longitude, lostFromDate: '2026-12-17', lostToDate: '2026-12-17', publicTags: ['蓝色'], publisher: peer, publishedAt: date }
const claim = { id: 'claim', claim: { id: 'claim', version: '1', status: 'PENDING' }, item: { id: item.id, version: '1', status: item.status, isClaimed: false }, itemName: item.name, itemRemoved: false, updatedAt: date, allowedActions: ['WITHDRAW'] }
const candidate = { id: 'candidate', status: 'ACTIVE', canApply: true, score: 85, reason: { ruleVersion: 1, categoryMatched: true, areaMatched: true, matchedTags: ['蓝色'], foundTimeUnknown: false }, unavailableReason: null, item: { ...item, areaLabel: area.label }, loss: null, readAt: null, ignoredAt: null }
const comment = { id: 'comment', body: '我在图书馆见过。', author: peer, createdAt: date, item: { id: item.id, name: item.name, removed: false } }
const cursorPage = items => ({ items, nextCursor: null })
const batches = {
  detail: [['/items/found', '.detail-facts-surface'], ['/items', '.tag-wall-item']],
  matching: [['/notices', '.notice-tile'], ['/notices/notice', '.notice-detail-card'], ['/me/reports', '.report-link'], ['/me/reports/report', '.match-panel .candidate'], ['/me/items/found/candidates', '.candidate'], ['/items/found/claim', 'form.match-panel'], ['/me/claims', '.match-list a'], ['/me/items/found/claims', '.match-list a'], ['/me/claims/claim', '#claim-timeline']],
  social: [['/me', '.profile-links'], ['/me/items', '.item-tile'], ['/me/comments', '.comments-list'], ['/me/conversations', '.conversation-list'], ['/me/conversations/conversation', '.message-history']],
  forms: [['/items/new', '.item-form'], ['/items/found/edit', '.item-form'], ['/me/reports/new', '.report-form'], ['/me/reports/report/edit', '.report-form'], ['/login', '.auth-form', true], ['/register', '.auth-form', true], ['/map', '.map-results'], ['/missing-page', '.section-page']],
}
async function main() {
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve))
  const browser = await chromium.launch({ headless: true })
  try {
    const requested = process.env.GLASS_BATCH ? [process.env.GLASS_BATCH] : Object.keys(batches)
    for (const batch of requested) for (const [pathname, selector, guest] of batches[batch]) {
      const page = await browser.newPage({ viewport: { width: Number(process.env.GLASS_WIDTH || 390), height: 844 }, deviceScaleFactor: 2, reducedMotion: 'reduce' })
      const errors = []
      page.on('pageerror', error => errors.push(error.message))
      await mockAmap(page)
      await page.route('**/api/v1/**', async route => {
        const url = new URL(route.request().url())
        const endpoint = url.pathname.slice(7)
        let data
        if (endpoint === '/me') {
          if (guest) return route.fulfill({ status: 401, json: { error: { code: 'AUTH_REQUIRED', message: '请先登录' } } })
          data = { profile: person, csrfToken: 'fixture', expiresAt: '2099-01-01T00:00:00Z' }
        } else if (endpoint === '/catalog/areas') data = [area]
        else if (endpoint === '/catalog/categories') data = [category]
        else if (endpoint === '/items') data = cursorPage([item])
        else if (endpoint === '/map/points') data = { points: [{ id:item.id, type:'found', title:item.name, text:item.description, latitude:item.latitude, longitude:item.longitude, href:'/items/found', image:item.coverUrl, categoryId:item.categoryId, publishedAt:item.publishedAt, area:area.label, publisher:peer.nickname, tags:item.publicTags }], truncated:false }
        else if (endpoint === '/items/found') data = item
        else if (endpoint === '/items/found/comments') data = cursorPage([comment])
        else if (endpoint === '/notices') data = cursorPage([notice])
        else if (endpoint === '/notices/notice') data = notice
        else if (endpoint === '/me/items') data = cursorPage([{ ...item, publisher: person }])
        else if (endpoint === '/me/items/found') data = { ...item, publisher: person }
        else if (endpoint.endsWith('/candidates')) {
          const filter = url.searchParams.get('filter')
          if (filter === 'READ') await new Promise(resolve => setTimeout(resolve, 600))
          data = cursorPage(filter === 'NEW' ? [candidate] : [])
        }
        else if (endpoint === '/me/reports') data = cursorPage([report])
        else if (endpoint === '/me/reports/report') data = { report, privateProof: '仅测试', photoUrl: cover }
        else if (endpoint.endsWith('/notice')) data = { notice: null }
        else if (endpoint === '/me/claims' || endpoint === '/me/items/found/claims') data = cursorPage([claim])
        else if (endpoint === '/me/claims/claim') data = { summary: claim, proof: '测试核验信息', rejectionReason: null, reportId: report.id, contactUserId: peer.id, publisher: false, timeline: [{ action: 'APPLY', fromStatus: null, toStatus: 'PENDING', createdAt: date, reasonCode: null }] }
        else if (endpoint === '/me/comments') data = cursorPage([comment])
        else if (endpoint === '/me/conversations') data = cursorPage([{ id: 'conversation', peer, updatedAt: date, lastMessage: { body: '你好，请问物品还在吗？', hasImage: false } }])
        else if (endpoint.endsWith('/messages')) {
          const older = url.searchParams.has('cursor')
          if (older) await new Promise(resolve => setTimeout(resolve, 600))
          const currentMessage = { id: 'message', clientMsgId: 'message', sender: peer, body: '你好，请问物品还在吗？', imageUrl: null, createdAt: date }
          const olderMessage = { ...currentMessage, id: 'older', clientMsgId: 'older', body: '早上好', createdAt: '2026-12-17T08:00:00+08:00' }
          data = { items: [older ? olderMessage : currentMessage], nextCursor: older ? null : 'older', latestCursor: null, peer }
        }
        else return route.fulfill({ status: 404, json: { error: { code: 'FIXTURE_NOT_FOUND', message: '测试接口未配置' } } })
        return route.fulfill({ json: { data } })
      })
      await page.goto(`http://127.0.0.1:${server.address().port}${pathname}`)
      await page.locator(selector).first().waitFor({ timeout: 12000 })
      await page.evaluate(() => document.fonts.ready)
      const layout = await page.evaluate(() => ({ width: innerWidth, documentWidth: document.documentElement.scrollWidth,
        mainWidth: document.querySelector('.main-content').scrollWidth, mainClient: document.querySelector('.main-content').clientWidth,
        heading: document.querySelector('.main-content h1')?.innerText, background: getComputedStyle(document.body).backgroundImage }))
      assert.equal(layout.documentWidth, layout.width, `${pathname}: horizontal page overflow`)
      assert.ok(layout.mainWidth <= layout.mainClient + 1, `${pathname}: content overflow`)
      assert.match(layout.background, /radial-gradient/)
      assert.ok(layout.heading, `${pathname}: no page title`)
      assert.deepEqual(errors, [], `${pathname}: uncaught runtime errors`)
      if (pathname === '/items') {
        const textLayer = await page.locator('.tag-wall-item').first().evaluate(el => ({ filter: getComputedStyle(el).backdropFilter, backgroundFilter: getComputedStyle(el, '::after').backdropFilter, rotation: getComputedStyle(el.closest('.tag-wall-swing')).rotate, font: getComputedStyle(el.querySelector('h3')).fontFamily }))
        assert.equal(textLayer.filter, 'none')
        assert.match(textLayer.backgroundFilter, /blur/)
        assert.equal(textLayer.rotation, 'none')
        assert.match(textLayer.font, /Microsoft YaHei/)
      }
      if (pathname === '/me/items/found/candidates') {
        const previous = await page.locator('.candidate').elementHandle()
        await page.getByRole('button', { name: '已读', exact: true }).click()
        await page.locator('.candidate-list[aria-busy="true"]').waitFor()
        assert.equal(await previous.evaluate(el => el.isConnected), true, 'filtered candidates should remain mounted while fetching')
        await page.getByRole('button', { name: '新线索', exact: true }).click()
        await page.locator('.candidate-list[aria-busy="false"]').waitFor()
        await page.waitForTimeout(650)
        assert.equal(await page.locator('.candidate').count(), 1, 'ignore the delayed result from the previous filter')
      }
      if (pathname === '/me/conversations/conversation') {
        await page.getByRole('button', { name: '加载更早的留言' }).click()
        await page.locator('.message-history[aria-busy="true"]').waitFor()
        assert.ok(await page.getByText('你好，请问物品还在吗？').isVisible())
        assert.equal(await page.locator('.list-feedback').count(), 0, 'keep history stable while fetching older messages')
        await page.getByText('早上好').waitFor()
        assert.equal(await page.locator('.message-history > li').count(), 2)
      }
      const filename = pathname.slice(1).replaceAll('/', '-') || 'home'
      if (process.env.GLASS_SCREENSHOTS) {
        await page.waitForFunction(() => [...document.querySelectorAll('.q-img')].filter(el => { const box = el.getBoundingClientRect(); return box.width && box.height && box.top < innerHeight && box.bottom > 0 }).every(el => el.matches('.photo-placeholder') || el.querySelector('.q-img__image--loaded, .q-img__content .q-img__error')))
        await page.screenshot({ path: path.join(process.env.GLASS_SCREENSHOTS, `${batch}-${filename}.png`) })
      }
      if (pathname === '/items') {
        await page.getByRole('link', { name: '我的评论', exact: true }).click()
        await page.locator('.comments-list').waitFor()
        assert.equal(new URL(page.url()).pathname, '/me/comments')
      }
      if (pathname === '/me/claims/claim') {
        await page.getByRole('button', { name: '撤回申请' }).click()
        await page.locator('dialog[open]').waitFor()
        assert.ok(await page.getByRole('button', { name: '确认', exact: true }).isVisible())
        if (process.env.GLASS_SCREENSHOTS) await page.screenshot({ path: path.join(process.env.GLASS_SCREENSHOTS, 'matching-claim-dialog.png') })
        await page.getByRole('button', { name: '取消', exact: true }).click()
        await page.locator('dialog[open]').waitFor({ state: 'hidden' })
      }
      if (pathname === '/map') {
        await page.getByRole('button', { name: '放大地图' }).click()
        await page.getByRole('button', { name: '缩小地图' }).click()
        const navLayers = await page.locator('.map-page-nav .glass-surface').evaluateAll(elements => elements.map(element => {
          const style = getComputedStyle(element, '::after')
          return { background: style.backgroundImage, filter: style.backdropFilter }
        }))
        assert.equal(navLayers.length, 2)
        for (const layer of navLayers) {
          assert.match(layer.background, /linear-gradient/)
          assert.doesNotMatch(layer.background, /rgba\(/)
          assert.equal(layer.filter, 'none')
        }
        assert.equal(await page.locator('.campus-map-canvas').evaluate(element => getComputedStyle(element).isolation), 'isolate')
        await page.locator('.map-results .q-item').first().click()
        await page.locator('.map-detail-sheet').waitFor()
        if (process.env.GLASS_SCREENSHOTS) await page.screenshot({ path: path.join(process.env.GLASS_SCREENSHOTS, 'forms-map-sheet.png') })
        await page.getByRole('button', { name: '关闭标点详情' }).click()
        await page.locator('.map-detail-sheet').waitFor({ state: 'hidden' })
        await page.emulateMedia({ reducedMotion: 'no-preference' })
        await page.locator('.bottom-nav-inner').evaluate(nav => {
          nav.dataset.slideCount = '0'
          nav.addEventListener('transitionrun', event => {
            if (event.pseudoElement === '::before' && event.propertyName === 'transform') {
              nav.dataset.slideCount = String(Number(nav.dataset.slideCount) + 1)
            }
          })
        })
        for (const target of ['/me', '/items', '/notices', '/map']) {
          const tab = page.locator(`nav a[href="${target}"]`)
          await tab.hover()
          assert.equal(await tab.locator('.q-focus-helper').evaluate(el => getComputedStyle(el).opacity), '0')
          await tab.click()
          await page.locator(`nav a.q-tab--active[href="${target}"]`).waitFor()
          assert.equal(await tab.evaluate(el => getComputedStyle(el).backgroundColor), 'rgba(0, 0, 0, 0)')
          assert.equal(await tab.locator('.q-focus-helper').evaluate(el => getComputedStyle(el).opacity), '0')
          assert.equal(await tab.locator('.q-ripple').count(), 0)
          await page.waitForFunction(() => {
            const nav = document.querySelector('.bottom-nav-inner')
            const tab = nav.querySelector('.q-tab--active')
            const pill = getComputedStyle(nav, '::before')
            const offset = new DOMMatrix(pill.transform)
            const navBox = nav.getBoundingClientRect()
            const tabBox = tab.getBoundingClientRect()
            return Math.abs(navBox.x + parseFloat(pill.left) + offset.m41 - tabBox.x) < 1 &&
              Math.abs(navBox.y + parseFloat(pill.top) + offset.m42 - tabBox.y) < 1 &&
              pill.opacity === '1'
          })
        }
        assert.equal(await page.locator('.bottom-nav-inner').getAttribute('data-slide-count'), '4')
      }
      if (pathname === '/me') {
        await page.locator('.assistant-nav').click()
        await page.locator('#assistant-panel').waitFor({ state: 'visible' })
        await page.getByRole('button', { name: '选择技能', exact: true }).click()
        await page.locator('.skill-popup').waitFor({ state: 'visible' })
        assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), layout.width)
        if (process.env.GLASS_SCREENSHOTS) await page.screenshot({ path: path.join(process.env.GLASS_SCREENSHOTS, 'social-assistant.png') })
        await page.getByRole('button', { name: '关闭技能弹窗' }).click()
        await page.getByRole('button', { name: '收起', exact: true }).click()
        await page.locator('#assistant-panel').waitFor({ state: 'hidden' })
      }
      console.log(batch, pathname, layout.heading, 'PASS')
      await page.close()
    }
  } finally { await browser.close(); server.close() }
}
main().catch(error => { console.error(error); server.close(); process.exitCode = 1 })
