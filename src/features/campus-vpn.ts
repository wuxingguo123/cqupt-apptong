// The portal checks the current session and shows its login form when needed.
export const campusVpnPortalUrl = 'https://vpn.cqupt.edu.cn/portal/#!/service'
let portalPage = '/pages/vpn/index'
// #ifdef APP-PLUS
portalPage = '/pages/vpn/portal'
// #endif
export const campusVpnPortalPage = portalPage

const vpnActivity = 'cn.cqupt.apptong.sparevpn.CampusVpnActivity'

export function campusTunnelState(): 'unavailable' | 'idle' | 'pending' | 'connected' | 'noSportsRoute' {
  // #ifdef APP-PLUS
  if (typeof plus !== 'undefined' && plus.os.name === 'Android') {
    try {
      const state = plus.android.invoke(vpnActivity, 'connectionState')
      if (state === 'CONNECTED') return 'connected'
      if (state === 'NO_SPORTS_ROUTE') return 'noSportsRoute'
      if (state === 'IDLE') return 'idle'
      if (state === 'CONNECTING' || state === 'VERIFYING' || state === 'STOPPING') return 'pending'
    } catch {
      // Standard HBuilder hosts do not include the optional VPN module.
    }
  }
  // #endif
  return 'unavailable'
}

export function openCampusTunnel() {
  // #ifdef APP-PLUS
  try {
    if (campusTunnelState() !== 'unavailable') {
      const invoke = plus.android.invoke.bind(plus.android) as (target: string, method: string, host: object) => unknown
      invoke(vpnActivity, 'open', plus.android.runtimeMainActivity())
      return
    }
  } catch {
    // Keep the web portal available even if the native activity cannot start.
  }
  // #endif
  uni.showToast({ title: '当前设备或安装包不支持内置 VPN', icon: 'none' })
}
