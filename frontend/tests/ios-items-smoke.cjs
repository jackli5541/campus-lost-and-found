// Run after npm run build. Uses fixture responses without touching real data.
const assert = require('node:assert/strict')
const fs = require('node:fs')
const http = require('node:http')
const path = require('node:path')
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')
const dist = path.resolve(__dirname, '../dist')
const types = { '.js': 'text/javascript', '.css': 'text/css', '.html': 'text/html', '.woff2': 'font/woff2', '.png': 'image/png' }
const server = http.createServer((req, res) => {
  const target = path.resolve(dist, '.' + new URL(req.url, 'http://localhost').pathname)
  const file = target.startsWith(dist + path.sep) && fs.existsSync(target) && fs.statSync(target).isFile() ? target : path.join(dist, 'index.html')
  res.setHeader('Content-Type', types[path.extname(file)] || 'application/octet-stream')
  fs.createReadStream(file).pipe(res)
})
const area = { id: 1, label: '图书馆', latitude: 27.92, longitude: 120.69 }
const names = ['黑色折叠伞', '浅绿色水杯', '蓝色笔袋', '校园卡套', '无线耳机', '钥匙扣', '帆布包', '笔记本']
const art = [
  '<path d="M48 82Q120 0 192 82Q168 69 144 82Q120 68 96 82Q72 68 48 82Z" fill="#303640"/><path d="M120 82v38q0 18 16 12" stroke="#303640" stroke-width="6" fill="none" stroke-linecap="round"/>',
  '<rect x="93" y="45" width="54" height="87" rx="14" fill="#86BDA1"/><rect x="90" y="34" width="60" height="18" rx="5" fill="#39745B"/><path d="M146 52q35-12 12 25" stroke="#39745B" stroke-width="5" fill="none"/>',
  '<rect x="51" y="60" width="138" height="57" rx="22" fill="#557CA7"/><path d="M69 74h105" stroke="#D6E5F5" stroke-width="3"/><path d="M165 74v10" stroke="#D6E5F5" stroke-width="5"/>',
  '<rect x="81" y="30" width="78" height="104" rx="10" fill="#CFAC85"/><rect x="92" y="50" width="56" height="63" rx="5" fill="#F9F9FB"/><rect x="100" y="60" width="18" height="28" rx="3" fill="#94B9B5"/><path d="M125 65h15m-15 10h15m-40 25h40" stroke="#8B8B90" stroke-width="3"/>',
  '<rect x="79" y="48" width="82" height="73" rx="23" fill="#FFFFFF" stroke="#BFC0C6" stroke-width="2"/><path d="M80 73h80" stroke="#BFC0C6" stroke-width="2"/><circle cx="120" cy="92" r="4" fill="#34C759"/>',
  '<circle cx="120" cy="38" r="17" stroke="#9D9DA2" stroke-width="5" fill="none"/><path d="M120 61q-28-23-36 3q-6 19 36 52q42-33 36-52q-8-26-36-3Z" fill="#CE7277"/>',
  '<path d="M79 60h82l12 69H67Z" fill="#99A59F"/><path d="M101 63V47q0-19 19-19t19 19v16" stroke="#6A7771" stroke-width="6" fill="none"/>',
  '<rect x="81" y="28" width="78" height="107" rx="6" fill="#79A47B"/><path d="M97 31v101m12-78h32m-32 12h32" stroke="#D8E6CD" stroke-width="3"/>'
]
const cover = index => 'data:image/svg+xml,' + encodeURIComponent(`<svg xmlns="http://www.w3.org/2000/svg" viewBox="${index === 1 ? '40 -40 160 240' : '0 0 240 160'}"><rect x="0" y="-40" width="240" height="240" fill="#F2F2F7"/><ellipse cx="120" cy="137" rx="65" ry="5" fill="#D6D6DB"/>${art[index]}</svg>`)
const items = names.map((name, index) => ({ id: `fixture-${index}`, name, status: index % 3 === 2 ? 'CLAIMED' : 'OPEN',
  area, publicDescription: '在校园公共区域拾获。', coverUrl: cover(index), publishedAt: '2026-12-17T08:30:00+08:00',
  publisher: { id: 'fixture', nickname: '同学', avatarUrl: null }, isClaimed: index % 3 === 2 }))

async function main() {
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve))
  const browser = await chromium.launch({ args: ['--no-sandbox'] })
  try {
    for (const [name, size] of [['small-mobile', { width: 320, height: 667 }], ['mobile', { width: 375, height: 812 }], ['desktop', { width: 1440, height: 900 }]]) {
      const page = await browser.newPage({ viewport: size, deviceScaleFactor: 1 })
      const errors = []
      const listRequests = []
      let failNextOpen = false
      page.on('pageerror', error => errors.push(error.message))
      await page.route('**/api/v1/**', async route => {
        const url = new URL(route.request().url())
        const endpoint = url.pathname.slice(7)
        const data = value => route.fulfill({ json: { data: value } })
        if (endpoint === '/me') return route.fulfill({ status: 401, json: { error: { code: 'AUTH_REQUIRED', message: '请先登录' } } })
        if (endpoint === '/catalog/areas') return data([area])
        if (endpoint === '/items/fixture-0') return data({ ...items[0], description: items[0].publicDescription,
          publicTags: [], pickupPlace: '图书馆服务台', contactLabel: '站内联系' })
        if (endpoint === '/items/fixture-0/comments') return data({ items: [], nextCursor: null })
        if (endpoint === '/items') {
          const q = url.searchParams.get('q')
          const status = url.searchParams.get('status')
          const limit = Number(url.searchParams.get('limit') || 20)
          const offset = Number(url.searchParams.get('cursor') || 0)
          listRequests.push({ q, status, limit, offset })
          const matches = items.filter(item => (!q || item.name.includes(q)) && (!status || item.status === status))
          if (status) await new Promise(resolve => setTimeout(resolve, 650))
          if (status === 'OPEN' && failNextOpen) {
            failNextOpen = false
            return route.fulfill({ status: 503, json: { error: { code: 'UNAVAILABLE', message: '测试请求失败' } } })
          }
          return data({ items: matches.slice(offset, offset + limit), nextCursor: offset + limit < matches.length ? String(offset + limit) : null })
        }
        return data([])
      })
      await page.goto(`http://127.0.0.1:${server.address().port}/items`)
      await page.locator('.tag-wall-item').first().waitFor()
      await page.evaluate(() => document.fonts.ready)
      const properties = await page.evaluate(() => {
        const nav = document.querySelector('.bottom-nav').getBoundingClientRect()
        const content = document.querySelector('.main-content').getBoundingClientRect()
        const icon = document.querySelector('.bottom-nav .q-icon')
        return { navigationWidth: nav.width, navigationHeight: nav.height, contentLeft: content.left,
          overflow: document.documentElement.scrollWidth > innerWidth, bg: getComputedStyle(document.body).backgroundImage,
          glass: getComputedStyle(document.querySelector('.tag-wall-item'), '::after').backdropFilter,
          tagRadius: getComputedStyle(document.querySelector('.tag-wall-item')).borderRadius,
          heading: getComputedStyle(document.querySelector('h1')).fontSize, icon: getComputedStyle(icon).fontFamily,
          columns: getComputedStyle(document.querySelector('.tag-wall-grid')).gridTemplateColumns.split(' ').length }
      })
      assert.match(properties.bg, /radial-gradient/)
      assert.equal(properties.glass, 'blur(16px) saturate(2)')
      assert.equal(properties.tagRadius, '22px')
      assert.equal(properties.heading, '22px')
      assert.match(properties.icon, /Material Symbols Outlined/)
      assert.equal(properties.overflow, false)
      assert.equal(properties.columns, name === 'desktop' ? 3 : 2)
      const firstTag = page.locator('.tag-wall-item').first()
      const portrait = page.locator('.tag-wall-item').nth(1).locator('.q-img__image--loaded')
      await portrait.waitFor()
      assert.equal(await portrait.evaluate(el => el.naturalHeight > el.naturalWidth && getComputedStyle(el).objectFit === 'cover'), true)
      const filterBar = page.locator('.feed-filter-bar')
      assert.equal(await filterBar.evaluate(el => el.scrollWidth > el.clientWidth), false)
      assert.equal(await page.locator('.feed-tools').count(), 0)
      assert.equal(await page.locator('.header-date').count(), 1)
      const cardLayout = await page.evaluate(() => {
        const tag = document.querySelector('.tag-wall-item')
        const photo = tag.querySelector('.tag-wall-photo')
        const photoRect = photo.getBoundingClientRect()
        const bar = document.querySelector('.feed-filter-bar')
        const open = tag.querySelector('.item-status.open')
        return {
          cardTop: tag.getBoundingClientRect().top,
          columns: getComputedStyle(bar).flexWrap,
          photoRatio: photoRect.width / photoRect.height,
          statusBg: getComputedStyle(open).backgroundColor,
          metadataSize: getComputedStyle(tag.querySelector('.card-metadata')).fontSize,
          dockBg: getComputedStyle(document.querySelector('.bottom-nav')).backgroundColor
        }
      })
      assert.ok(Math.abs(cardLayout.photoRatio - 4 / 3) < .04)
      assert.equal(cardLayout.statusBg, 'rgb(255, 230, 214)')
      assert.equal(cardLayout.metadataSize, '13px')
      assert.equal(cardLayout.columns, 'nowrap')
      if (name !== 'desktop') {
        assert.ok(cardLayout.cardTop < 255, 'first card should start near the top')
        assert.equal(cardLayout.dockBg, 'rgba(255, 255, 255, 0.88)')
        const dock = page.locator('.bottom-nav')
        const dockBox = await dock.boundingBox()
        assert.equal(dockBox.x, 12)
        assert.equal(dockBox.height, 64)
        assert.equal(dockBox.y + dockBox.height, size.height - 12)
        assert.equal(await dock.evaluate(el => getComputedStyle(el).backdropFilter), 'blur(20px) saturate(1.6)')
        assert.equal(await dock.locator('.bottom-nav-inner').evaluate(el => getComputedStyle(el).backgroundColor), 'rgba(0, 0, 0, 0)')
        assert.equal(await dock.locator('.assistant-nav').count(), 0)
        const buttonBox = await page.getByRole('button', { name: '寻物助手', exact: true }).boundingBox()
        assert.deepEqual(buttonBox, { x: size.width - 68, y: size.height - 140, width: 52, height: 52 })
        assert.equal(await page.locator('.main-content').evaluate(el => getComputedStyle(el).paddingBottom), '96px')
        await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
        const unobscured = await page.evaluate(() => document.querySelector('.tag-wall-slot:last-child').getBoundingClientRect().bottom <= Math.min(document.querySelector('.bottom-nav').getBoundingClientRect().top, document.querySelector('.assistant-nav').getBoundingClientRect().top))
        assert.ok(unobscured, 'last card must scroll completely above the navigation and the assistant button')
        await page.evaluate(() => window.scrollTo(0, 0))
      }
      assert.equal(await firstTag.locator('.card-description').innerText(), items[0].publicDescription)
      assert.equal(await firstTag.locator('.card-publisher').innerText(), items[0].publisher.nickname)
      assert.equal(await firstTag.locator('time').getAttribute('datetime'), items[0].publishedAt)
      assert.notEqual(await firstTag.locator('.item-status').evaluate(el => getComputedStyle(el).color),
        await page.locator('.tag-wall-item--claimed .item-status').first().evaluate(el => getComputedStyle(el).color))
      for (const target of ['/items/new', '/me/conversations', '/login', '/me', '/map', '/notices']) {
        assert.ok(await page.locator(`a[href="${target}"]`).count(), `Missing route entry: ${target}`)
      }
      assert.ok(await page.locator('.assistant-nav').isVisible())
      if (name !== 'desktop') assert.equal(properties.navigationWidth, size.width - 24)
      else { assert.equal(properties.navigationWidth, 224); assert.ok(properties.contentLeft >= 224) }
      if (process.env.IOS_SCREENSHOTS) {
        await page.waitForFunction(count => [...document.querySelectorAll('.tag-wall-item')].slice(0, count)
          .every(card => card.querySelector('.q-img__image--loaded') && !card.querySelector('.photo-placeholder')), properties.columns)
        await page.screenshot({ path: path.join(process.env.IOS_SCREENSHOTS, `items-${name}.png`) })
      }
      const tagBox = await firstTag.boundingBox()
      await page.mouse.move(tagBox.x + tagBox.width / 2, tagBox.y + tagBox.height / 2)
      await page.mouse.down()
      await page.mouse.move(tagBox.x + tagBox.width / 2 + 30, tagBox.y + tagBox.height / 2, { steps: 8 })
      await page.waitForFunction(() => document.querySelector('.tag-wall-swing').style.transform.startsWith('rotate('))
      const radians = await firstTag.evaluate(el => Math.abs(Math.atan2(new DOMMatrix(getComputedStyle(el.closest('.tag-wall-swing')).transform).b, new DOMMatrix(getComputedStyle(el.closest('.tag-wall-swing')).transform).a)))
      assert.ok(radians <= Math.PI / 180 + .00001, 'swing must stay within one degree')
      await page.mouse.up()
      assert.equal(new URL(page.url()).pathname, '/items', 'dragging a tag must not open its detail page')
      await page.waitForFunction(() => document.querySelector('.tag-wall-swing').style.transform === '')
      await firstTag.click()
      await page.locator('.detail-facts-surface').waitFor()
      assert.equal(new URL(page.url()).pathname, '/items/fixture-0')
      await page.goBack()
      await firstTag.waitFor()
      await page.waitForFunction(() => !document.documentElement.classList.contains('item-view-transition'))
      await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }))
      await page.waitForFunction(() => window.scrollY === 0)
      const tag = await page.locator('.tag-wall-item').first().elementHandle()
      const headerBefore = await page.locator('.site-header').boundingBox()
      const navBefore = await page.locator('.bottom-nav').boundingBox()
      await page.getByRole('button', { name: '已认领', exact: true }).click()
      await page.locator('.feed-results[aria-busy="true"]').waitFor()
      assert.equal(await page.locator('.tag-wall-item').count(), 6)
      assert.equal(await tag.evaluate(el => el.isConnected), true)
      assert.deepEqual(await page.locator('.site-header').boundingBox(), headerBefore, 'header should not jump during filtering')
      assert.deepEqual(await page.locator('.bottom-nav').boundingBox(), navBefore, 'navigation should remain anchored')
      assert.equal(await page.locator('.list-feedback').count(), 0)
      if (process.env.IOS_SCREENSHOTS) await page.screenshot({ path: path.join(process.env.IOS_SCREENSHOTS, `items-filter-pending-${name}.png`) })
      await page.waitForFunction(() => document.querySelectorAll('.tag-wall-item').length === 2)
      await page.getByRole('button', { name: '全部', exact: true }).click()
      await page.waitForFunction(() => document.querySelectorAll('.tag-wall-item').length === 6)
      await page.getByRole('button', { name: '下一页' }).click()
      await page.getByText('帆布包', { exact: true }).waitFor()
      const requestsAfterNext = listRequests.length
      await page.getByRole('button', { name: '上一页' }).click()
      await page.getByText('黑色折叠伞', { exact: true }).waitFor()
      assert.equal(listRequests.length, requestsAfterNext, 'previous page should use the bounded cache')
      await page.getByRole('button', { name: '列表', exact: true }).click()
      await page.locator('.item-row').first().waitFor()
      assert.equal(await page.locator('.item-row').count(), 8)
      assert.equal(await page.locator('.featured-item').count(), 1)
      assert.equal(await page.locator('.recent-item').count(), 7)
      assert.equal(await page.locator('.item-row .q-img').count(), 8)
      if (name !== 'desktop') {
        for (const selector of ['.featured-photo', '.recent-photo']) {
          const photo = page.locator(selector).first()
          const box = await photo.boundingBox()
          assert.ok(Math.abs(box.width / box.height - 4 / 3) < .04)
          await photo.locator('.q-img__image--loaded').waitFor()
          assert.equal(await photo.locator('.q-img__image--loaded').evaluate(el => getComputedStyle(el).objectPosition), '50% 0%')
        }
        await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight))
        assert.ok(await page.evaluate(() =>
          document.querySelector('.recent-item:last-child').getBoundingClientRect().bottom <= document.querySelector('.assistant-nav').getBoundingClientRect().top
        ))
        await page.evaluate(() => window.scrollTo(0, 0))
      }
      for (const [index, item] of items.entries()) {
        const row = page.locator('.item-row').nth(index)
        assert.equal(await row.locator('.card-description').innerText(), item.publicDescription)
        assert.equal(await row.locator('.card-publisher').innerText(), item.publisher.nickname)
        assert.equal(await row.locator('time').getAttribute('datetime'), item.publishedAt)
        assert.equal(await row.evaluate(el => el.classList.contains('item-row--claimed')), item.isClaimed)
      }
      assert.notEqual(await page.locator('.item-row .item-status').first().evaluate(el => getComputedStyle(el).color),
        await page.locator('.item-row--claimed .item-status').first().evaluate(el => getComputedStyle(el).color))
      if (process.env.IOS_SCREENSHOTS) {
        await page.waitForFunction(() => document.querySelector('.featured-photo .q-img__image--loaded'))
        await page.screenshot({ path: path.join(process.env.IOS_SCREENSHOTS, `items-list-${name}.png`) })
      }
      await page.getByRole('button', { name: '详情：黑色折叠伞' }).click()
      await page.locator('.item-preview-meta').getByText(items[0].publisher.nickname, { exact: true }).waitFor()
      await page.getByRole('button', { name: '关闭详情' }).click()
      const featured = await page.locator('.featured-item').elementHandle()
      await page.getByRole('button', { name: '已认领', exact: true }).click()
      await page.locator('.feed-results[aria-busy="true"]').waitFor()
      assert.equal(await page.locator('.item-row').count(), 8, 'keep previous rows during a slow filter request')
      assert.equal(await featured.evaluate(el => el.isConnected), true, 'do not remount the results while loading')
      assert.equal(await page.locator('.list-feedback').count(), 0, 'do not flash a skeleton over loaded results')
      assert.match(await page.getByRole('button', { name: '已认领', exact: true }).evaluate(el => getComputedStyle(el).transitionProperty), /background-color/)
      await page.waitForFunction(() => document.querySelectorAll('.item-row').length === 2)
      assert.equal(listRequests.at(-1).status, 'CLAIMED', 'status must be sent to server')
      failNextOpen = true
      await page.getByRole('button', { name: '待认领', exact: true }).click()
      await page.locator('.feed-results[aria-busy="true"]').waitFor()
      assert.equal(await page.locator('.item-row').count(), 2, 'retain the claimed results until the new request completes')
      await page.getByText('当前仍显示上次结果。').waitFor()
      assert.equal(await page.locator('.item-row').count(), 2, 'preserve old results on a failed filter request')
      await page.getByRole('button', { name: '重试', exact: true }).click()
      await page.waitForFunction(() => document.querySelectorAll('.item-row').length === 6)
      await page.getByRole('button', { name: '已认领', exact: true }).click()
      await page.locator('.feed-results[aria-busy="true"]').waitFor()
      await page.getByRole('button', { name: '全部', exact: true }).click()
      await page.waitForFunction(() => document.querySelectorAll('.item-row').length === 8 && document.querySelector('.feed-results').getAttribute('aria-busy') === 'false')
      await page.waitForTimeout(750)
      assert.equal(await page.locator('.item-row').count(), 8, 'discard the superseded status response')
      await page.getByRole('button', { name: '筛选地点，当前：全部地点' }).click()
      await page.getByRole('button', { name: '图书馆', exact: true }).click()
      await page.getByRole('searchbox', { name: '搜索拾获物' }).click()
      assert.equal(await page.getByRole('searchbox', { name: '搜索拾获物' }).evaluate(input => document.activeElement === input), true)
      await page.getByRole('searchbox', { name: '搜索拾获物' }).fill('没有此物品')
      await page.getByText('当前没有符合条件的拾获物。').waitFor()
      assert.deepEqual(errors, [])
      console.log(name, properties, 'PASS')
      await page.close()
    }
  } finally { await browser.close(); server.close() }
}
main().catch(error => { console.error(error); server.close(); process.exitCode = 1 })
