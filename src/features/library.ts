export const libraryUrl = 'https://zw.cqupt.edu.cn/'
const casService = 'http://zw.cqupt.edu.cn/api/auth/cas/callback?client=mobile'
export const libraryLoginUrl = `https://ids.cqupt.edu.cn/authserver/login?service=${encodeURIComponent(casService)}`

export function libraryMapImage(path?: string) {
  if (!path) return
  const relative = path.startsWith(libraryUrl) ? '/' + path.slice(libraryUrl.length) : path
  if (/^\/uploads\/(?:floors|backgrounds)\/[a-zA-Z0-9_-]+\.(?:jpe?g|png|webp)$/i.test(relative)) {
    return libraryUrl + relative.slice(1)
  }
}

export function libraryTicketUrl(location: string) {
  const prefix = `${casService.replace('http:', 'https:')}&ticket=`
  const url = location.replace(/^http:/, 'https:')
  if (url.startsWith(prefix) && /^[A-Za-z0-9._~-]{1,512}$/.test(url.slice(prefix.length))) return url
}

export function libraryConfirmationCode(location: string) {
  const prefix = `${libraryUrl}#/auth/callback?code=`
  const url = location.replace(/^http:/, 'https:')
  if (!url.startsWith(prefix)) return
  try {
    const code = decodeURIComponent(url.slice(prefix.length))
    if (/^[A-Za-z0-9._~+/-]{1,512}={0,2}$/.test(code)) return code
  } catch {
    return undefined
  }
}
