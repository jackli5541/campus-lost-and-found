export interface MapPosition {
  latitude: number
  longitude: number
  accuracy?: number
}

// AMap.Geolocation converts browser coordinates into the same GCJ-02
// coordinate system used by published map markers.
interface GeoResult {
  position?: { getLng(): number; getLat(): number }
  accuracy?: number
}
interface GeoSdk {
  plugin(name: string, callback: () => void): void
  Geolocation: new (options: Record<string, unknown>) => {
    getCurrentPosition(callback: (status: string, result: GeoResult) => void): void
  }
}

export function locateCurrentPosition(amap: typeof AMap): Promise<MapPosition> {
  return new Promise((resolve, reject) => {
    const sdk = amap as unknown as GeoSdk
    const message = '无法获取当前位置，请检查浏览器定位权限和网络，或手动在地图上选择位置。'
    let settled = false
    const finish = (point?: MapPosition) => {
      if (settled) return
      settled = true
      window.clearTimeout(timer)
      if (point) resolve(point)
      else reject(new Error(message))
    }
    const timer = window.setTimeout(() => finish(), 15000)
    try {
      sdk.plugin('AMap.Geolocation', () => {
        if (settled) return
        try {
          const locator = new sdk.Geolocation({
            enableHighAccuracy: true, convert: true, timeout: 10000,
            noIpLocate: 3, GeoLocationFirst: true, getCityWhenFail: false,
            showButton: false, showMarker: false, showCircle: false,
            panToLocation: false, zoomToAccuracy: false,
          })
          locator.getCurrentPosition((status, result) => {
            const latitude = result?.position?.getLat(), longitude = result?.position?.getLng()
            if (status !== 'complete' || latitude == null || longitude == null || !Number.isFinite(latitude) || !Number.isFinite(longitude)) {
              finish()
              return
            }
            finish({ latitude, longitude, accuracy: Number.isFinite(result.accuracy) ? result.accuracy : undefined })
          })
        } catch { finish() }
      })
    } catch { finish() }
  })
}

export function distanceMeters(a: MapPosition, b: MapPosition): number {
  const radians = Math.PI / 180
  const deltaLat = (b.latitude - a.latitude) * radians
  const deltaLng = (b.longitude - a.longitude) * radians
  const h = Math.sin(deltaLat / 2) ** 2
    + Math.cos(a.latitude * radians) * Math.cos(b.latitude * radians) * Math.sin(deltaLng / 2) ** 2
  return 6371000 * 2 * Math.asin(Math.sqrt(Math.min(1, h)))
}
