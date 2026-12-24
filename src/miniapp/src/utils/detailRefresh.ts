const DETAIL_REFRESH_KEY = 'moments.detailRefresh'

export function thumbnailMediaUrl(path: string): string {
  return path.replace(/\/content(?=$|\?)/, '/thumbnail')
}

export function markDetailChanged(): void {
  try {
    uni.setStorageSync(DETAIL_REFRESH_KEY, '1')
  } catch {
    // A failed marker must not block the interaction itself.
  }
}

export function consumeDetailChanged(): boolean {
  try {
    if (String(uni.getStorageSync(DETAIL_REFRESH_KEY) || '') !== '1') return false
    uni.removeStorageSync(DETAIL_REFRESH_KEY)
    return true
  } catch {
    return false
  }
}
