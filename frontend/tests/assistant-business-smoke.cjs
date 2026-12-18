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
    async function assertSeparateAssistant() {
      const boxes = await page.locator('.bottom-nav-inner a.q-tab').evaluateAll(elements =>
        elements.map(element => ({ label: element.innerText.trim().split('\n').at(-1), x: element.getBoundingClientRect().x, width: element.getBoundingClientRect().width })))
      const assistant = await page.locator('.assistant-nav').boundingBox()
      const desktop = page.viewportSize().width >= 1150
      assert.equal(await page.locator('.assistant-nav-label').isVisible(), desktop)
      assert.equal(await page.locator('.assistant-nav').getAttribute('aria-label'), '寻物助手')
      const nav = await page.locator('.bottom-nav-inner').boundingBox()
      assert.ok(assistant && Math.abs(assistant.width - assistant.height) < 1, 'Assistant button must be circular')
      assert.ok(desktop ? assistant.y >= nav.y + nav.height : assistant.y + assistant.height <= nav.y, 'Assistant must sit outside the main navigation')
      const order = boxes.sort((a, b) => a.x - b.x).map(box => box.label)
      assert.deepEqual(order, ['招领', '寻物', '地图', '我的'])
    }
    async function assertAssistantTheme() {
      const colors = await page.locator('#assistant-panel').evaluate(panel => {
        const theme = getComputedStyle(document.documentElement)
        const assistant = getComputedStyle(panel)
        return {
          primary: theme.getPropertyValue('--primary').trim(),
          assistantPrimary: assistant.getPropertyValue('--primary').trim(),
          ink: theme.getPropertyValue('--ink').trim(),
          assistantInk: assistant.getPropertyValue('--ink').trim(),
          logo: getComputedStyle(panel.querySelector('.assistant-brand > .q-icon')).color,
        }
      })
      assert.equal(colors.assistantPrimary, colors.primary, 'Assistant should inherit the system primary color')
      assert.equal(colors.assistantInk, colors.ink, 'Assistant should inherit system text color')
      assert.equal(colors.logo, 'rgb(0, 98, 204)', 'Assistant icon should use the system accent')
    }
    await page.addInitScript(() => {
      const start = document.startViewTransition?.bind(document)
      window.itemTransitions = 0
      window.pageTransitions = 0
      window.pageAnimations = 0
      document.addEventListener('animationstart', event => {
        if (event.animationName === 'route-page-in') window.pageAnimations++
      })
      if (start) document.startViewTransition = update => {
        if (document.documentElement.classList.contains('item-view-transition')) window.itemTransitions++
        if (document.documentElement.classList.contains('page-view-transition')) window.pageTransitions++
        return start(update)
      }
    })
    await require('./amap-fixture.cjs').mockAmap(page)
    const writes = []
    let reportNotice = null
    const item = {
      id: '12345678-1234-1234-1234-123456789abc', name: '蓝色笔记本', description: '蓝色封皮',
      publicDescription: '蓝色封皮', status: 'OPEN', area: { id: 2, label: '图书馆' },
      coverUrl: 'data:image/svg+xml,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" width="160" height="120"><rect width="160" height="120" fill="steelblue"/></svg>'),
      publishedAt: '2026-12-16T06:30:00Z', publisher: { id: 'peer', nickname: '周同学', avatarUrl: null },
      version: '1', category: { id: 4, label: '书籍' }, publicTags: ['蓝色'],
    }
    await page.route('**/api/v1/**', async route => {
      const request = route.request()
      const endpoint = new URL(request.url()).pathname
      if (endpoint === '/api/v1/assistant/chat/stream') {
        const body = request.postDataBuffer().toString('utf8')
        if (body.includes('filename="supplement.png"')) {
          assert.ok(body.includes('"skill":"auto"') && body.includes('继续完善发布确认卡'), 'Photo-only follow-up must continue the publication')
          const reply = { answer: '已补全发布草稿。', results: [{ type: 'publish', data: {
            name: '另一件蓝色笔记本', description: '蓝色封皮，长方形。', pickupPlace: '图书馆服务台',
            contactLabel: '请站内联系发布者', categoryId: 4, areaId: 2, publicTags: ['蓝色'],
          }}] }
          return route.fulfill({ contentType: 'application/x-ndjson', body: JSON.stringify({ type: 'done', reply }) + '\n' })
        }
        if (body.includes('我还想发布另一件物品')) {
          const reply = { answer: '请上传物品照片。', results: [{ type: 'publish', data: {
            name: '待补充照片的物品', categoryId: 4, areaId: 2, pickupPlace: '图书馆服务台',
          }}] }
          return route.fulfill({ contentType: 'application/x-ndjson', body: JSON.stringify({ type: 'done', reply }) + '\n' })
        }
        if (body.includes('把刚才的照片发布')) {
          assert.ok(!body.includes('filename="sample.png"'), 'Previous photo should be reused locally for confirmation')
          const reply = { answer: '已准备拾获发布草稿，请核对位置。', results: [{ type: 'publish', data: {
            name: '蓝色笔记本', description: '蓝色封皮的笔记本，图书馆拾获。', pickupPlace: '图书馆服务台',
            contactLabel: '请站内联系发布者', categoryId: 4, areaId: 2, publicTags: ['蓝色'], usePreviousPhoto: true,
          }}] }
          return route.fulfill({ contentType: 'application/x-ndjson', body: JSON.stringify({ type: 'queued' }) + '\n' + JSON.stringify({ type: 'done', reply }) + '\n' })
        }
        if (body.includes('filename="sample.png"')) {
          assert.ok(body.includes('"skill":"describe"'), 'Photo-only messages must request the editable description')
          assert.ok(body.includes('请根据照片生成拾获描述'), 'Expected a prompt with the photo')
          const reply = { answer: '已生成草稿', results: [{ type: 'description', description: '蓝色封皮的笔记本' }] }
          return route.fulfill({ contentType: 'application/x-ndjson', body: JSON.stringify({ type: 'done', reply }) + '\n' })
        }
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
      else if (endpoint === '/api/v1/items' && request.method() === 'GET') data = { items: [item], nextCursor: null }
      else if (endpoint === '/api/v1/items/' + item.id) data = item
      else if (endpoint.endsWith('/comments')) data = { items: [], nextCursor: null }
      else if (endpoint === '/api/v1/catalog/categories') data = [{ id: 4, label: '书籍' }]
      else if (endpoint === '/api/v1/catalog/areas') data = [{ id: 2, label: '图书馆', latitude: 27.9, longitude: 120.7 }]
      else if (endpoint === '/api/v1/media' && request.method() === 'POST') {
        assert.ok(request.postDataBuffer().toString('utf8').includes('filename="sample.png"'))
        data = { assetId: 'photo-1' }
      } else if (endpoint === '/api/v1/items' && request.method() === 'POST') {
        writes.push({ body: request.postDataJSON(), key: request.headers()['idempotency-key'] })
        data = { id: 'published-1', version: '1', status: 'OPEN' }
      }
      else if (endpoint === '/api/v1/me/reports' && request.method() === 'POST') {
        writes.push({ body: request.postDataJSON(), key: request.headers()['idempotency-key'] })
        data = { id: 'report-1', version: '1', status: 'OPEN' }
      } else if (endpoint === '/api/v1/me/reports/report-1/notice') {
        if (request.method() === 'PUT') {
          reportNotice = { id: 'notice-1', ...request.postDataJSON(), active: true, visible: true }
        }
        data = { notice: reportNotice }
      } else if (endpoint === '/api/v1/me/reports/report-1') {
        data = { report: { id: 'report-1', status: 'OPEN', category: { label: '书籍' }, area: { label: '图书馆' }, publicTags: ['蓝色', '横线'] } }
      } else if (endpoint.endsWith('/candidates')) data = { items: [], nextCursor: null }
      await route.fulfill({ json: { data } })
    })
    await page.goto('http://127.0.0.1:' + server.address().port + '/items')
    await assertSeparateAssistant()
    await page.locator('.assistant-nav').click()
    await assertAssistantTheme()
    const popup = page.getByRole('dialog', { name: '添加图片' })
    const imageButton = page.getByRole('button', { name: '添加图片', exact: true })
    await imageButton.click()
    await popup.getByRole('button', { name: /选择物品照片/ }).waitFor()
    await page.waitForFunction(() => {
      const history = document.querySelector('.assistant-history').getBoundingClientRect()
      const popup = document.querySelector('.skill-popup').getBoundingClientRect()
      const composer = document.querySelector('.chat-input-box').getBoundingClientRect()
      return history.bottom <= popup.top && popup.bottom <= composer.top
    })
    await imageButton.click()
    await popup.waitFor({ state: 'hidden' })
    if (process.env.ASSISTANT_SCREENSHOT_DIR) await page.screenshot({ path: path.join(process.env.ASSISTANT_SCREENSHOT_DIR, 'assistant-theme-mobile.png') })
    await page.getByRole('textbox', { name: '聊天消息' }).fill('找一下蓝色笔记本并登记寻物')
    await page.getByRole('checkbox', { name: /同意将本次材料/ }).check()
    await page.getByRole('button', { name: '发送', exact: true }).click()
    const panel = page.locator('#assistant-panel')
    const resultCard = panel.getByRole('link', { name: /蓝色笔记本/ })
    await resultCard.waitFor()
    const confirmation = page.getByRole('button', { name: '确认登记并公开', exact: true })
    await confirmation.waitFor()
    assert.equal(writes.length, 0, 'Draft must never perform a write')
    assert.equal(reportNotice, null)
    assert.equal(await panel.getByRole('checkbox', { name: '同时公开寻物启事' }).isChecked(), true)
    await page.getByLabel('公开特征（逗号分隔）').fill('蓝色，横线')
    await page.getByLabel('私密核验线索（可选，仅本次提交）').fill('首页有我自己写下的特殊标记')
    await confirmation.click()
    assert.equal(writes.length, 0, 'No map point must block submission')
    await page.evaluate(() => { window.mockLocationFailure = true })
    await panel.getByRole('button', { name: '定位当前位置' }).click()
    await panel.getByText(/无法获取当前位置/).waitFor()
    assert.equal(await panel.getByText(/已标记位置/).count(), 0)
    await page.evaluate(() => { window.mockLocationFailure = false })
    await panel.getByRole('button', { name: '定位当前位置' }).click()
    await panel.getByText(/估计精度约 23 米/).waitFor()
    await panel.getByText(/27.92510, 120.70480/).waitFor()
    await panel.getByLabel('遗失位置地图').click()
    await panel.getByText(/已标记位置/).waitFor()
    await confirmation.click()
    await page.getByText('寻物登记成功').waitFor()
    assert.equal(reportNotice.title, '寻找蓝色、横线的书籍')
    assert.ok(!JSON.stringify(reportNotice).includes('首页有我自己写下的特殊标记'))
    assert.equal(writes.length, 1)
    assert.ok(writes[0].key, 'Idempotency key missing')
    assert.deepEqual(writes[0].body.publicTags, ['蓝色', '横线'])
    assert.equal(writes[0].body.categoryId, 4)
    assert.equal(writes[0].body.areaId, 2)
    assert.equal(writes[0].body.latitude, 27.90123)
    assert.equal(writes[0].body.longitude, 120.70456)
    assert.equal(writes[0].body.privateProof, '首页有我自己写下的特殊标记')
    assert.equal(await confirmation.count(), 0)
    const feedCard = page.locator('.tag-wall-item')
    const detailTitle = page.getByRole('heading', { name: item.name, level: 1 })
    const assistantButton = page.locator('.assistant-nav')
    await feedCard.waitFor()
    await resultCard.click()
    await detailTitle.waitFor()
    await panel.waitFor({ state: 'hidden' })
    assert.equal(await page.evaluate(() => window.itemTransitions), 0, 'Mobile assistant navigation must skip the shared transition')
    await assistantButton.click()
    await resultCard.waitFor()
    await panel.locator('.assistant-source').getByText(item.name, { exact: false }).waitFor()

    await page.setViewportSize({ width: 1440, height: 900 })
    await assertSeparateAssistant()
    await assertAssistantTheme()
    if (process.env.ASSISTANT_SCREENSHOT_DIR) await page.screenshot({ path: path.join(process.env.ASSISTANT_SCREENSHOT_DIR, 'assistant-theme-desktop.png') })
    await page.getByRole('button', { name: '返回', exact: true }).click()
    await feedCard.waitFor()
    await resultCard.click()
    await detailTitle.waitFor()
    await panel.waitFor()
    assert.equal(await page.evaluate(() => window.itemTransitions), 0, 'Desktop assistant navigation must skip the shared transition')

    await panel.getByRole('button', { name: '收起', exact: true }).click()
    await page.getByRole('button', { name: '返回', exact: true }).click()
    await feedCard.waitFor()
    const before = await page.evaluate(() => window.itemTransitions)
    await feedCard.click()
    await detailTitle.waitFor()
    if (await page.evaluate(() => typeof document.startViewTransition === 'function')) {
      assert.equal(await page.evaluate(() => window.itemTransitions), before + 1, 'The feed must keep its normal transition')
    }
    await assistantButton.click()
    await panel.locator('input[type=file]').setInputFiles({
      name: 'sample.png', mimeType: 'image/png',
      buffer: Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aSuoAAAAASUVORK5CYII=', 'base64'),
    })
    await panel.getByRole('button', { name: '发送', exact: true }).click()
    const photoDraft = panel.getByRole('textbox', { name: '图片描述草稿' })
    await photoDraft.waitFor()
    assert.equal(await photoDraft.inputValue(), '蓝色封皮的笔记本')
    await panel.getByRole('textbox', { name: '聊天消息' }).fill('把刚才的照片发布，图书馆拾获并放在服务台')
    await panel.getByRole('button', { name: '发送', exact: true }).click()
    const publishCard = panel.locator('.business-card').filter({ hasText: '拾获物发布确认' })
    await publishCard.getByRole('img', { name: '待发布照片预览' }).waitFor()
    await publishCard.getByText(/已按所选区域中心预填/).waitFor()
    assert.equal(await publishCard.getByLabel('物品名称').inputValue(), '蓝色笔记本')
    assert.match(await publishCard.getByLabel('公开描述').inputValue(), /蓝色封皮/)
    assert.equal(await publishCard.getByLabel('联系说明').inputValue(), '请站内联系发布者')
    assert.equal(writes.length, 1, 'Publish draft must not write automatically')
    await publishCard.getByRole('button', { name: '确认发布' }).click()
    await publishCard.getByText('拾获物发布成功').waitFor()
    assert.equal(writes.length, 2)
    assert.equal(writes[1].body.coverMediaId, 'photo-1')
    assert.equal(writes[1].body.latitude, 27.9)
    assert.equal(writes[1].body.longitude, 120.7)
    await panel.getByRole('textbox', { name: '聊天消息' }).fill('我还想发布另一件物品，图书馆服务台领取')
    await panel.getByRole('button', { name: '发送', exact: true }).click()
    const incomplete = panel.locator('.business-card').filter({ hasText: '拾获物发布确认' }).last()
    await incomplete.getByLabel('物品名称').waitFor()
    assert.equal(await incomplete.getByLabel('物品名称').inputValue(), '待补充照片的物品')
    await panel.locator('input[type=file][hidden]').setInputFiles({
      name: 'supplement.png', mimeType: 'image/png',
      buffer: Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aSuoAAAAASUVORK5CYII=', 'base64'),
    })
    await panel.getByRole('button', { name: '发送', exact: true }).click()
    await panel.getByText('已生成补充照片后的新版发布草稿。').waitFor()
    const completedDraft = panel.locator('.business-card').filter({ hasText: '拾获物发布确认' }).last()
    await completedDraft.getByRole('img', { name: '待发布照片预览' }).waitFor()
    assert.equal(await completedDraft.getByLabel('物品名称').inputValue(), '另一件蓝色笔记本')
    assert.equal(writes.length, 2, 'Photo supplement must not publish automatically')
    await panel.getByRole('button', { name: '收起', exact: true }).click()
    const pageBefore = await page.evaluate(() => window.pageAnimations)
    const snapshotsBefore = await page.evaluate(() => window.pageTransitions)
    await page.locator('nav a[href="/notices"]').click()
    await page.getByRole('heading', { name: '寻物启事', exact: true }).waitFor()
    await page.waitForFunction(before => window.pageAnimations === before + 1, pageBefore)
    assert.equal(await page.evaluate(() => window.pageTransitions), snapshotsBefore, 'Ordinary navigation must animate the live page')
    assert.equal(await page.locator('.notice-page').evaluate(el => getComputedStyle(el).opacity), '1', 'Keep the glass backdrop fully opaque during animation')
    await page.waitForFunction(() => !document.querySelector('.route-page-enter-active'))
    await page.emulateMedia({ reducedMotion: 'reduce' })
    const reducedBefore = await page.evaluate(() => window.pageAnimations)
    await page.locator('nav a[href="/map"]').click()
    await page.getByRole('heading', { name: '校园失物招领地图', exact: true }).waitFor()
    assert.equal(await page.evaluate(() => window.pageAnimations), reducedBefore, 'Reduced motion must skip navigation animations')
    console.log('PASS: registration confirmation, mobile and desktop detail navigation, photo-only upload, editable description, reused-photo publication')
  } finally {
    await browser.close()
    server.close()
  }
})().catch(error => { console.error(error); server.close(); process.exit(1) })
