const sdkScript = `
  window.AMap = {
    Map: class {
      constructor(container, options) { this.container = container; this.zoom = options.zoom; this.center = options.center }
      on(type, callback) {
        if (type === 'complete') setTimeout(callback, 0);
        if (type === 'click') this.container.addEventListener('click', () => callback({ lnglat: { getLat: () => 27.90123, getLng: () => 120.70456 } }));
      }
      add(markers) { for (const marker of [].concat(markers)) if (marker.content) this.container.append(marker.content) }
      remove(markers) { for (const marker of [].concat(markers)) marker.content?.remove() }
      destroy() { this.container.replaceChildren() }
      setZoomAndCenter(zoom, center) { this.zoom = zoom; this.center = center }
      setFitView() {}
      setZoom(zoom) { this.zoom = zoom }
      getZoom() { return this.zoom }
      panTo(center) { this.center = center }
    },
    Marker: class { constructor(options) { this.content = options.content } setPosition(position) { this.position = position } },
    plugin(name, callback) { callback() },
    Geolocation: class {
      getCurrentPosition(callback) {
        if (window.mockLocationFailure) callback('error', {})
        else callback('complete', { position: { getLat: () => 27.9251, getLng: () => 120.7048 }, accuracy: 23 })
      }
    }
  };
  window.___onAPILoaded();
`
async function mockAmap(page) {
  await page.route('https://webapi.amap.com/maps?**', route => route.fulfill({
    contentType: 'application/javascript', body: sdkScript,
  }))
}
module.exports = { mockAmap }
